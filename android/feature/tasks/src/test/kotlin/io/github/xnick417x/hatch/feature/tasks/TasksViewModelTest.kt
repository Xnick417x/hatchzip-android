package io.github.xnick417x.hatch.feature.tasks

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

class TasksViewModelTest {
    private val tasks = FakeTaskRepository()
    private val ops = FakeOperationsRepository()
    private val files = FakeFileRepository()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun vm(engineError: String? = null, saved: SavedStateHandle = SavedStateHandle()) =
        TasksViewModel(tasks, ops, files, engineError, saved)

    @Test
    fun mapsTasksWithWhatIsOnDisk() = runTest {
        val paused = extractTask(1, phase = TaskPhase.PAUSED, resumable = true)
        files.existing = setOf(paused.request.archive)
        tasks.tasks.value = listOf(paused)
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val state = vm.state.first { !it.loading && it.tasks.isNotEmpty() && TaskAction.OPEN_ARCHIVE in it.tasks[0].actions }
        val card = state.tasks.single()
        assertEquals(PhaseLabel.PAUSED, card.phase)
        // The output folder is not there, so there is nothing to open.
        assertFalse(TaskAction.OPEN_FOLDER in card.actions)
        assertTrue(TaskAction.CONTINUE in card.actions)
        assertTrue(state.canClearFinished.not())
        assertFalse(state.isEmpty)
    }

    @Test
    fun emptyWhenNothingAtAll() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        assertTrue(vm.state.first { !it.loading }.isEmpty)
    }

    @Test
    fun engineErrorTurnsOffEngineActions() = runTest {
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.FAILED))
        val vm = vm(engineError = "no library")
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val state = vm.state.first { !it.loading }
        assertEquals("no library", state.engineError)
        assertFalse(TaskAction.RETRY in state.tasks.single().actions)
        vm.resume(1)
        assertTrue(tasks.calls.isEmpty())
    }

    @Test
    fun restoreAsksFirstThenRuns() = runTest {
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.PAUSED, resumable = true))
        val saved = SavedStateHandle()
        val vm = vm(saved = saved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.effect.test {
            vm.requestRestore(1)
            assertNotNull(vm.state.first { it.confirmRestore != null }.confirmRestore)
            assertTrue(tasks.calls.isEmpty())
            // The question survives the view model being made again, as after process death.
            assertEquals(1L, saved.get<Long>("restore"))
            vm.confirmRestore()
            assertEquals(listOf("restore 1"), tasks.calls)
            assertEquals(TasksEffect.RestoreStarted("big.zip"), awaitItem())
        }
        assertNull(vm.state.value.confirmRestore)
    }

    @Test
    fun restoreConfirmGoesAwayWhenTheTaskCanNoLongerRestore() = runTest {
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.PAUSED, resumable = true))
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.requestRestore(1)
        assertNotNull(vm.state.first { it.confirmRestore != null }.confirmRestore)
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.QUEUED, resumable = true))
        assertNull(vm.state.first { it.tasks.single().task.phase == TaskPhase.QUEUED }.confirmRestore)
    }

    @Test
    fun cancelRestoreDoesNothing() = runTest {
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.PAUSED, resumable = true))
        val vm = vm()
        vm.requestRestore(1)
        vm.cancelRestore()
        vm.confirmRestore()
        assertTrue(tasks.calls.isEmpty())
    }

    @Test
    fun clearFinishedClearsBoth() = runTest {
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.EXTRACTED))
        ops.operations.value = listOf(OperationState(1, FileOperation.Delete(listOf("/a")), OperationStatus.DONE))
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val s = vm.state.first { !it.loading }
        assertTrue(s.canClearFinished)
        assertTrue(s.canClearFinishedOperations)
        vm.clearFinished()
        assertEquals(listOf("clearFinished"), tasks.calls)
        assertEquals(listOf("clearFinished"), ops.calls)
    }

    @Test
    fun clearFinishedOperationsOnlyClearsOperations() = runTest {
        tasks.tasks.value = listOf(extractTask(1, phase = TaskPhase.EXTRACTED))
        ops.operations.value = listOf(OperationState(1, FileOperation.Delete(listOf("/a")), OperationStatus.DONE))
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        assertTrue(vm.state.first { !it.loading }.canClearFinishedOperations)
        vm.clearFinishedOperations()
        assertTrue(tasks.calls.isEmpty())
        assertEquals(listOf("clearFinished"), ops.calls)
    }

    @Test
    fun operationCardsCarryTheirFolder() = runTest {
        ops.operations.value = listOf(
            OperationState(4, FileOperation.Compress(listOf("/a/b"), "/a/b.zip"), OperationStatus.DONE),
        )
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val card = vm.state.first { it.operations.isNotEmpty() }.operations.single()
        assertEquals("/a", card.showFolder)
        assertEquals(listOf(OperationAction.SHOW, OperationAction.DISMISS), card.actions)
        vm.cancelOperation(4)
        vm.dismissOperation(4)
        assertEquals(listOf("cancel 4", "dismiss 4"), ops.calls)
    }

    @Test
    fun openFolderIsAnEffect() = runTest {
        val vm = vm()
        vm.effect.test {
            vm.openFolder("/x")
            vm.openArchive("/y.zip")
            assertEquals(TasksEffect.OpenFolder("/x"), awaitItem())
            assertEquals(TasksEffect.OpenArchive("/y.zip"), awaitItem())
        }
    }
}
