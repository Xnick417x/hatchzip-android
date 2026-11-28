package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.TrashItem
import kotlinx.coroutines.Dispatchers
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

class TrashViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val trash = FakeTrash()
    private val operations = FakeOperations()
    private val old = TrashItem("1", "old.txt", "$ROOT/old.txt", "$ROOT/.HatchZipTrash/files/1", deletedAt = 10, size = 100, isDirectory = false)
    private val new = TrashItem("2", "new", "$ROOT/Docs/new", "$ROOT/.HatchZipTrash/files/2", deletedAt = 20, size = 50, isDirectory = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        trash.items.value = listOf(old, new)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun readsTheTrashOnOpenNewestFirst() = runTest(dispatcher) {
        val vm = TrashViewModel(trash, operations)
        assertEquals(1, trash.refreshes)
        assertFalse(vm.state.value.loading)
        assertEquals(listOf("2", "1"), vm.state.value.items.map { it.id })
    }

    @Test
    fun restoresTheSelection() = runTest(dispatcher) {
        val vm = TrashViewModel(trash, operations)
        vm.toggle("1")
        vm.restoreSelected()
        assertEquals(FileOperation.Restore(listOf(old)), operations.enqueued.single())
        assertFalse(vm.state.value.selecting)
    }

    @Test
    fun deletingForeverAsksFirst() = runTest(dispatcher) {
        val vm = TrashViewModel(trash, operations)
        vm.toggle("2")
        vm.requestDeleteSelected()
        assertEquals(TrashDialog.DeleteForever(listOf(new)), vm.state.value.dialog)
        assertTrue(operations.enqueued.isEmpty())
        vm.confirm()
        assertEquals(FileOperation.EmptyTrash(listOf(new)), operations.enqueued.single())
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun emptyingTheTrashCountsEverything() = runTest(dispatcher) {
        val vm = TrashViewModel(trash, operations)
        vm.requestEmpty()
        val d = vm.state.value.dialog as TrashDialog.EmptyAll
        assertEquals(2, d.items.size)
        assertEquals(150L, d.bytes)
        vm.dismissDialog()
        assertTrue(operations.enqueued.isEmpty())
    }

    @Test
    fun saysWhenARestoreFinishes() = runTest(dispatcher) {
        val vm = TrashViewModel(trash, operations)
        val messages = mutableListOf<BrowserMessage>()
        backgroundScope.launch { vm.messages.collect { messages += it } }
        vm.selectAll()
        vm.restoreSelected()
        assertTrue(vm.state.value.working)
        operations.finishedFlow.emit(OperationState(id = 1, operation = operations.enqueued.single(), status = OperationStatus.DONE))
        assertEquals(listOf<BrowserMessage>(BrowserMessage.Done(OperationKind.RESTORE, 2)), messages)
        assertFalse(vm.state.value.working)
    }

    @Test
    fun selectionDropsItemsThatLeftTheTrash() = runTest(dispatcher) {
        val vm = TrashViewModel(trash, operations)
        vm.selectAll()
        trash.items.value = listOf(old)
        assertEquals(setOf("1"), vm.state.value.selection)
    }
}
