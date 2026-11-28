package io.github.xnick417x.hatch.feature.tasks

import io.github.xnick417x.hatch.files.Conflict
import io.github.xnick417x.hatch.files.ConflictChoice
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConflictViewModelTest {
    private val ops = FakeOperationsRepository()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun conflict(name: String, dirs: Boolean = false) = Conflict(
        source = "/src/$name",
        target = "/dst/$name",
        sourceIsDirectory = dirs,
        targetIsDirectory = dirs,
        sourceSize = 10,
        targetSize = 20,
        sourceModified = 1,
        targetModified = 2,
        merges = dirs,
    )

    private fun waiting(id: Long, c: Conflict) =
        OperationState(id, FileOperation.Copy(listOf(c.source), "/dst"), OperationStatus.WAITING, conflict = c)

    @Test
    fun findsTheFirstWaitingConflict() {
        val c = conflict("a.txt")
        val list = listOf(
            OperationState(1, FileOperation.Delete(listOf("/x")), OperationStatus.RUNNING),
            // A conflict left on a running operation is not a question.
            OperationState(2, FileOperation.Copy(listOf("/y"), "/dst"), OperationStatus.RUNNING, conflict = conflict("y")),
            waiting(3, c),
            waiting(4, conflict("b.txt")),
        )
        assertEquals(3L to c, waitingConflict(list))
        assertNull(waitingConflict(list.take(2)))
    }

    @Test
    fun choiceIsSentWithApplyToAll() = runTest {
        val vm = ConflictViewModel(ops)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        ops.operations.value = listOf(waiting(5, conflict("a.txt")))
        val ui = vm.state.first { it != null }!!
        assertEquals("a.txt", ui.name)
        assertFalse(ui.merges)
        vm.setApplyToAll(5, true)
        assertTrue(vm.state.first { it?.applyToAll == true }!!.applyToAll)
        vm.choose(5, ConflictChoice.KEEP_BOTH)
        assertEquals(listOf(Triple(5L, ConflictChoice.KEEP_BOTH, true)), ops.resolved)
    }

    @Test
    fun eachChoiceMapsToResolve() = runTest {
        val vm = ConflictViewModel(ops)
        for ((i, choice) in ConflictChoice.entries.withIndex()) {
            ops.operations.value = listOf(waiting(i.toLong(), conflict("f$i")))
            vm.choose(i.toLong(), choice)
        }
        assertEquals(ConflictChoice.entries.mapIndexed { i, c -> Triple(i.toLong(), c, false) }, ops.resolved)
    }

    @Test
    fun applyToAllDoesNotCarryOverToTheNextConflict() = runTest {
        val vm = ConflictViewModel(ops)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        ops.operations.value = listOf(waiting(5, conflict("a.txt")))
        vm.setApplyToAll(5, true)
        ops.operations.value = listOf(waiting(6, conflict("b.txt")))
        val next = vm.state.first { it?.operationId == 6L }!!
        assertFalse(next.applyToAll)
        vm.choose(6, ConflictChoice.SKIP)
        assertEquals(listOf(Triple(6L, ConflictChoice.SKIP, false)), ops.resolved)
    }

    @Test
    fun foldersMerge() = runTest {
        val vm = ConflictViewModel(ops)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        ops.operations.value = listOf(waiting(5, conflict("photos", dirs = true)))
        assertTrue(vm.state.first { it != null }!!.merges)
    }

    @Test
    fun aRestoreOfAFolderOverAFolderIsNotCalledAMerge() = runTest {
        val vm = ConflictViewModel(ops)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        ops.operations.value = listOf(waiting(5, conflict("photos", dirs = true).copy(merges = false)))
        assertFalse(vm.state.first { it != null }!!.merges)
    }

    @Test
    fun aTapOnAQuestionNoLongerShownIsIgnored() = runTest {
        val vm = ConflictViewModel(ops)
        val first = conflict("a.txt")
        ops.operations.value = listOf(waiting(5, conflict("b.txt")))
        vm.choose(5, ConflictChoice.REPLACE, shown = first)
        assertTrue(ops.resolved.isEmpty())
    }

    @Test
    fun staleAnswersAreDropped() = runTest {
        val vm = ConflictViewModel(ops)
        ops.operations.value = listOf(waiting(6, conflict("b.txt")))
        vm.choose(5, ConflictChoice.REPLACE)
        vm.cancel(5)
        assertTrue(ops.resolved.isEmpty())
        assertTrue(ops.calls.isEmpty())
    }

    @Test
    fun cancelStopsTheWholeOperation() = runTest {
        val vm = ConflictViewModel(ops)
        ops.operations.value = listOf(waiting(6, conflict("b.txt")))
        vm.cancel(6)
        assertEquals(listOf("cancel 6"), ops.calls)
        assertTrue(ops.resolved.isEmpty())
    }
}
