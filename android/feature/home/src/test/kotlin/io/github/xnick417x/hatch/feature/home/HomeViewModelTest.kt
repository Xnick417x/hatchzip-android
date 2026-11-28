package io.github.xnick417x.hatch.feature.home

import app.cash.turbine.test
import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.Recent
import io.github.xnick417x.hatch.engine.JournalRecord
import io.github.xnick417x.hatch.engine.TaskEvent
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val volumes = FakeVolumes()
    private val places = FakePlaces()
    private val tasks = FakeTasks()
    private val operations = FakeOperations()
    private val trash = FakeTrash()
    private val archives = FakeArchives()
    private val paths = FakePaths()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(engineAvailable: Boolean = true) = HomeViewModel(
        volumes = volumes,
        places = places,
        tasks = tasks,
        operations = operations,
        trash = trash,
        archives = archives,
        paths = paths,
        engineAvailable = engineAvailable,
        engineProblem = if (engineAvailable) null else "library missing",
        io = dispatcher,
    )

    // Keeps the state flow subscribed, as the screen does, and returns the view model.
    private fun TestScope.started(engineAvailable: Boolean = true): HomeViewModel {
        val vm = viewModel(engineAvailable)
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()
        return vm
    }

    @Test
    fun `sections are derived from every source`() = runTest(dispatcher) {
        places.bookmarkState.value = listOf(Bookmark("$ROOT/Books", "Books"), Bookmark("$ROOT/Work", "Work"))
        places.recentState.value = listOf(
            Recent("$ROOT/Download", isArchive = false, openedAt = 10),
            Recent("$ROOT/Download/a.zip", isArchive = true, openedAt = 20),
        )
        trash.items.value = listOf(trashItem("x"), trashItem("y"))
        val state = started().state.value

        assertFalse(state.loading)
        assertNull(state.error)
        assertEquals(listOf(ROOT), state.volumes.map { it.path })
        assertFalse(state.storageLoading)
        assertEquals(
            listOf(
                QuickTile.Folder("downloads", "$ROOT/Download"),
                QuickTile.Folder("music", "$ROOT/Music"),
                QuickTile.Trash(2),
                QuickTile.System("/"),
            ),
            state.quickAccess,
        )
        assertEquals(listOf("Books", "Work"), state.bookmarks.map { it.label })
        assertEquals("Internal storage/Books", state.bookmarks[0].location)
        assertFalse(state.bookmarks[0].canMoveUp)
        assertTrue(state.bookmarks[0].canMoveDown)
        assertTrue(state.bookmarks[1].canMoveUp)
        assertFalse(state.bookmarks[1].canMoveDown)
        // Newest first.
        assertEquals(listOf("a.zip", "Download"), state.recents.map { it.name })
        assertEquals("Internal storage/Download", state.recents[0].location)
        assertNull(state.activeWork)
        assertFalse(state.hasContinue)
    }

    @Test
    fun `storage shows loading until volumes are read`() = runTest(dispatcher) {
        volumes.volumes.value = emptyList()
        val vm = started()
        assertTrue(vm.state.value.storageLoading)
        volumes.volumes.value = listOf(volume())
        advanceUntilIdle()
        assertFalse(vm.state.value.storageLoading)
    }

    @Test
    fun `system root shows only when nothing else is mounted`() = runTest(dispatcher) {
        volumes.volumes.value = listOf(systemVolume)
        assertEquals(listOf("/"), started().state.value.volumes.map { it.path })
    }

    @Test
    fun `continue lists stopped extractions that can carry on`() = runTest(dispatcher) {
        tasks.tasks.value = listOf(
            extractTask(1, phase = TaskPhase.PAUSED),
            extractTask(2, phase = TaskPhase.PAUSED, interrupted = true),
            extractTask(3, phase = TaskPhase.NO_SPACE, resumable = false),
            extractTask(4, phase = TaskPhase.FAILED, resumable = true),
            // Without a journal a failed extraction starts over, so it is not "continue".
            extractTask(5, phase = TaskPhase.FAILED, resumable = false),
            extractTask(6, phase = TaskPhase.EXTRACTED, resumable = false),
            extractTask(7, phase = TaskPhase.WORKING),
            extractTask(8, phase = TaskPhase.FAILED, kind = TaskKind.TEST),
        )
        val state = started().state.value

        val byId = state.continueTasks.associateBy { it.id }
        assertEquals(setOf(1L, 2L, 3L, 4L), byId.keys)
        assertEquals(ResumeStatus.PAUSED, byId.getValue(1).status)
        assertEquals(ResumeStatus.INTERRUPTED, byId.getValue(2).status)
        assertEquals(ResumeStatus.NO_SPACE, byId.getValue(3).status)
        assertEquals(ResumeStatus.FAILED, byId.getValue(4).status)
        assertTrue(byId.getValue(1).canRestore)
        assertFalse(byId.getValue(3).canRestore)
        assertEquals("Internal storage/Download/game1", byId.getValue(1).output)
        assertEquals(0.25f, byId.getValue(1).fraction)
        // Most recently stopped first.
        assertEquals(listOf(4L, 3L, 2L, 1L), state.continueTasks.map { it.id })
    }

    @Test
    fun `active work follows the running item and counts the rest`() = runTest(dispatcher) {
        tasks.tasks.value = listOf(
            extractTask(1, phase = TaskPhase.QUEUED),
            extractTask(2, phase = TaskPhase.WORKING),
            extractTask(3, phase = TaskPhase.PAUSED),
        )
        operations.operations.value = listOf(
            OperationState(1, FileOperation.Copy(listOf("a", "b"), "/x"), status = OperationStatus.QUEUED),
            OperationState(2, FileOperation.Delete(listOf("c")), status = OperationStatus.DONE),
        )
        val vm = started()
        val work = vm.state.value.activeWork
        assertNotNull(work)
        val current = work!!.current as WorkItem.Task
        assertEquals("game2.zip", current.name)
        assertEquals(TaskPhase.WORKING, current.phase)
        assertEquals(2, work.more)

        tasks.tasks.value = emptyList()
        operations.operations.value = listOf(
            OperationState(1, FileOperation.Copy(listOf("a", "b"), "/x"), status = OperationStatus.RUNNING, bytesDone = 1, bytesTotal = 4),
        )
        advanceUntilIdle()
        val op = vm.state.value.activeWork!!.current as WorkItem.Operation
        assertEquals(OperationType.COPY, op.type)
        assertEquals(2, op.count)
        assertEquals(0.25f, op.fraction)
        assertEquals(0, vm.state.value.activeWork!!.more)
    }

    @Test
    fun `recent archives with a journal and no task are found once`() = runTest(dispatcher) {
        val half = "$ROOT/Download/half.7z"
        val known = "$ROOT/Download/game1.zip"
        val plain = "$ROOT/Download/plain.zip"
        archives.journals[half] = JournalRecord(output = "$ROOT/Download/half", keep = false, totalSize = 500, format = "7z")
        archives.journals[known] = JournalRecord(output = "$ROOT/Download/game1", keep = false, totalSize = 100, format = "zip")
        tasks.tasks.value = listOf(extractTask(1, archive = known))
        places.recentState.value = listOf(
            Recent(half, isArchive = true, openedAt = 3),
            Recent(known, isArchive = true, openedAt = 2),
            Recent(plain, isArchive = true, openedAt = 1),
            Recent("$ROOT/Download", isArchive = false, openedAt = 0),
        )
        val vm = started()

        val found = vm.state.value.halfExtracted
        assertEquals(listOf(half), found.map { it.path })
        assertEquals("Internal storage/Download/half", found[0].output)
        assertEquals(500L, found[0].totalSize)
        assertTrue(vm.state.value.hasContinue)
        // Folders are never asked about.
        assertEquals(setOf(half, known, plain), archives.progressCalls.toSet())

        // A new recent list only reads journals not read before.
        archives.progressCalls.clear()
        places.recentState.value = places.recentState.value + Recent("$ROOT/new.zip", isArchive = true, openedAt = 5)
        advanceUntilIdle()
        assertEquals(listOf("$ROOT/new.zip"), archives.progressCalls)

        // A refresh reads them all again, so a journal that went away is noticed.
        archives.progressCalls.clear()
        archives.journals.remove(half)
        vm.refresh()
        advanceUntilIdle()
        assertTrue(archives.progressCalls.containsAll(listOf(half, known, plain)))
        assertTrue(vm.state.value.halfExtracted.isEmpty())
    }

    @Test
    fun `a finished task updates its cached journal`() = runTest(dispatcher) {
        val path = "$ROOT/a.zip"
        archives.journals[path] = JournalRecord(output = "$ROOT/a", keep = false, totalSize = 1, format = "zip")
        places.recentState.value = listOf(Recent(path, isArchive = true, openedAt = 1))
        val vm = started()
        assertEquals(1, vm.state.value.halfExtracted.size)

        archives.journals.remove(path)
        tasks.finishedEvents.emit(TaskEvent(extractTask(9, archive = "$ROOT/a.zip", phase = TaskPhase.EXTRACTED)))
        advanceUntilIdle()
        assertTrue(vm.state.value.halfExtracted.isEmpty())
    }

    @Test
    fun `no journals are read when the engine is missing`() = runTest(dispatcher) {
        places.recentState.value = listOf(Recent("$ROOT/a.zip", isArchive = true, openedAt = 1))
        val state = started(engineAvailable = false).state.value
        assertFalse(state.engineAvailable)
        assertEquals("library missing", state.engineProblem)
        assertTrue(archives.progressCalls.isEmpty())
    }

    @Test
    fun `missing paths are flagged`() = runTest(dispatcher) {
        paths.missing += "$ROOT/Gone"
        paths.missing += "$ROOT/old.zip"
        archives.journals["$ROOT/old.zip"] = JournalRecord(output = "$ROOT/old", keep = false, totalSize = 1, format = "zip")
        places.bookmarkState.value = listOf(Bookmark("$ROOT/Gone", "Gone"), Bookmark("$ROOT/Here", "Here"))
        places.recentState.value = listOf(Recent("$ROOT/old.zip", isArchive = true, openedAt = 1))
        val state = started().state.value

        assertEquals(listOf(true, false), state.bookmarks.map { it.missing })
        assertTrue(state.recents.single().missing)
        // A missing archive is not offered as half extracted, and its journal is not read.
        assertTrue(state.halfExtracted.isEmpty())
        assertFalse("$ROOT/old.zip" in archives.progressCalls)
    }

    @Test
    fun `nothing is flagged missing without all files access`() = runTest(dispatcher) {
        paths.missing += "$ROOT/Gone"
        places.bookmarkState.value = listOf(Bookmark("$ROOT/Gone", "Gone"))
        val vm = started()
        vm.onAccessChanged(false)
        advanceUntilIdle()
        assertFalse(vm.state.value.bookmarks.single().missing)
        vm.onAccessChanged(true)
        advanceUntilIdle()
        assertTrue(vm.state.value.bookmarks.single().missing)
    }

    @Test
    fun `a refresh notices a path that came back`() = runTest(dispatcher) {
        paths.missing += "$ROOT/Card"
        places.bookmarkState.value = listOf(Bookmark("$ROOT/Card", "Card"))
        val vm = started()
        assertTrue(vm.state.value.bookmarks.single().missing)
        paths.missing.clear()
        vm.onResume()
        advanceUntilIdle()
        assertFalse(vm.state.value.bookmarks.single().missing)
        assertTrue(volumes.refreshes > 0)
    }

    @Test
    fun `continue delegates to the task repository`() = runTest(dispatcher) {
        tasks.tasks.value = listOf(extractTask(1))
        val vm = started()
        vm.continueTask(1)
        assertEquals(listOf(1L), tasks.resumed)
    }

    @Test
    fun `restore asks first then delegates`() = runTest(dispatcher) {
        tasks.tasks.value = listOf(extractTask(1))
        val vm = started()
        vm.requestRestore(1)
        advanceUntilIdle()
        assertEquals(HomeDialog.ConfirmRestore(1, "game1.zip"), vm.state.value.dialog)
        assertTrue(tasks.restored.isEmpty())

        vm.effects.test {
            vm.confirmRestore()
            assertEquals(HomeEffect.Message(HomeMessage.RestoreStarted("game1.zip")), awaitItem())
        }
        assertEquals(listOf(1L), tasks.restored)
        advanceUntilIdle()
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun `a restore the repository refuses says so`() = runTest(dispatcher) {
        tasks.tasks.value = listOf(extractTask(1))
        tasks.restoreResult = null
        val vm = started()
        vm.requestRestore(1)
        vm.effects.test {
            vm.confirmRestore()
            assertEquals(HomeEffect.Message(HomeMessage.RestoreNotStarted), awaitItem())
        }
    }

    @Test
    fun `restore is not offered for what can't be restored`() = runTest(dispatcher) {
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.NO_SPACE, resumable = false))
        val vm = started()
        vm.requestRestore(1)
        advanceUntilIdle()
        assertNull(vm.state.value.dialog)
        vm.confirmRestore()
        assertTrue(tasks.restored.isEmpty())
    }

    @Test
    fun `engine actions do nothing when the engine is missing`() = runTest(dispatcher) {
        tasks.tasks.value = listOf(extractTask(1))
        val vm = started(engineAvailable = false)
        vm.continueTask(1)
        vm.requestRestore(1)
        advanceUntilIdle()
        assertTrue(tasks.resumed.isEmpty())
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun `bookmarks move rename and remove`() = runTest(dispatcher) {
        places.bookmarkState.value = listOf(Bookmark("$ROOT/A", "A"), Bookmark("$ROOT/B", "B"), Bookmark("$ROOT/C", "C"))
        val vm = started()

        vm.moveBookmark("$ROOT/C", up = true)
        advanceUntilIdle()
        assertEquals(listOf(2 to 1), places.moves)
        vm.moveBookmark("$ROOT/A", up = true)
        vm.moveBookmark("$ROOT/B", up = false)
        advanceUntilIdle()
        // The first can't go up and the last can't go down.
        assertEquals(listOf(2 to 1), places.moves)

        vm.requestRenameBookmark("$ROOT/A")
        advanceUntilIdle()
        assertEquals(HomeDialog.RenameBookmark("$ROOT/A", "A"), vm.state.value.dialog)
        vm.confirmRenameBookmark("  Archive folder ")
        advanceUntilIdle()
        assertEquals("Archive folder", places.bookmarkState.value.first().label)
        assertNull(vm.state.value.dialog)

        vm.removeBookmark("$ROOT/B")
        advanceUntilIdle()
        assertEquals(listOf("Archive folder", "C"), vm.state.value.bookmarks.map { it.label })
    }

    @Test
    fun `recents are cleared only after confirming`() = runTest(dispatcher) {
        places.recentState.value = listOf(Recent("$ROOT/a.zip", true, 1), Recent("$ROOT/b", false, 2))
        val vm = started()
        vm.removeRecent("$ROOT/b")
        advanceUntilIdle()
        assertEquals(listOf("a.zip"), vm.state.value.recents.map { it.name })

        vm.confirmClearRecents()
        assertEquals(1, places.recentState.value.size)
        vm.requestClearRecents()
        advanceUntilIdle()
        assertEquals(HomeDialog.ConfirmClearRecents, vm.state.value.dialog)
        vm.confirmClearRecents()
        advanceUntilIdle()
        assertTrue(vm.state.value.recents.isEmpty())
    }

    @Test
    fun `opening checks the path again`() = runTest(dispatcher) {
        places.recentState.value = listOf(Recent("$ROOT/a.zip", true, 1))
        val vm = started()
        vm.effects.test {
            vm.openRecent("$ROOT/a.zip", isArchive = true)
            assertEquals(HomeEffect.OpenArchive("$ROOT/a.zip"), awaitItem())
            vm.openBookmark("$ROOT/Work")
            assertEquals(HomeEffect.OpenFolder("$ROOT/Work"), awaitItem())

            paths.missing += "$ROOT/a.zip"
            vm.openRecent("$ROOT/a.zip", isArchive = true)
            assertEquals(HomeEffect.Message(HomeMessage.NotFound("a.zip", isArchive = true)), awaitItem())
        }
        advanceUntilIdle()
        assertTrue(vm.state.value.recents.single().missing)
    }

    @Test
    fun `the trash is read once volumes are known`() = runTest(dispatcher) {
        volumes.volumes.value = emptyList()
        val vm = started()
        val before = trash.refreshes
        volumes.volumes.value = listOf(volume())
        advanceUntilIdle()
        assertEquals(before + 1, trash.refreshes)
        vm.refresh()
        advanceUntilIdle()
        assertEquals(before + 2, trash.refreshes)
        assertFalse(vm.state.value.refreshing)
    }

    @Test
    fun `a failure shows an error that retry clears`() = runTest(dispatcher) {
        places.failNext = true
        val vm = viewModel()
        // The view model's own probe collects first; make the screen's collection the one that fails.
        advanceUntilIdle()
        places.failNext = true
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()
        assertEquals(HomeError("disk on fire"), vm.state.value.error)

        vm.retry()
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.loading)
    }
}
