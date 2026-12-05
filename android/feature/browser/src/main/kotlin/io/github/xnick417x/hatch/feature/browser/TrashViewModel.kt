package io.github.xnick417x.hatch.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.TrashItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class TrashUiState(
    val loading: Boolean = true,
    val error: String? = null,
    // Newest first.
    val items: List<TrashItem> = emptyList(),
    // Item ids.
    val selection: Set<String> = emptySet(),
    val dialog: TrashDialog? = null,
    // An operation on the trash is running, so its buttons wait.
    val working: Boolean = false,
) {
    val selecting: Boolean get() = selection.isNotEmpty()
    val totalBytes: Long get() = items.sumOf { it.size }
    val selectedItems: List<TrashItem> get() = items.filter { it.id in selection }
}

internal sealed interface TrashDialog {
    data class DeleteForever(val items: List<TrashItem>) : TrashDialog {
        val bytes: Long get() = items.sumOf { it.size }
    }

    data class EmptyAll(val items: List<TrashItem>) : TrashDialog {
        val bytes: Long get() = items.sumOf { it.size }
    }

    data class ErrorDetails(val kind: OperationKind, val errors: List<String>) : TrashDialog
}

internal class TrashViewModel(
    private val trash: TrashAccess,
    private val operations: OperationsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(TrashUiState())
    val state: StateFlow<TrashUiState> = _state.asStateFlow()
    private val _effects = Channel<BrowserMessage>(Channel.BUFFERED)
    val messages: Flow<BrowserMessage> = _effects.receiveAsFlow()
    private val mine = HashSet<Long>()
    // Only the newest refresh reports; an older one finishing late can't show a stale error.
    private var refreshJob: kotlinx.coroutines.Job? = null

    init {
        viewModelScope.launch {
            trash.items.collect { list ->
                val sorted = list.sortedByDescending { it.deletedAt }
                val ids = sorted.mapTo(HashSet()) { it.id }
                _state.update { s -> s.copy(items = sorted, selection = s.selection.filterTo(HashSet()) { it in ids }) }
            }
        }
        viewModelScope.launch {
            operations.operations.collect { ops ->
                _state.update { s -> s.copy(working = ops.any { it.isActive && it.id in mine }) }
            }
        }
        viewModelScope.launch { operations.finished.collect(::onFinished) }
        refresh()
    }

    // Reads every volume's trash again; the screen calls it whenever it comes back.
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(error = null, loading = it.items.isEmpty()) }
            try {
                trash.refresh()
                _state.update { it.copy(loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.message.orEmpty()) }
            }
        }
    }

    fun toggle(id: String) {
        _state.update { s -> s.copy(selection = if (id in s.selection) s.selection - id else s.selection + id) }
    }

    fun selectAll() {
        _state.update { s -> s.copy(selection = s.items.mapTo(HashSet()) { it.id }) }
    }

    fun clearSelection() {
        _state.update { it.copy(selection = emptySet()) }
    }

    fun restoreSelected() {
        val items = _state.value.selectedItems
        if (items.isEmpty()) return
        enqueue(FileOperation.Restore(items))
        clearSelection()
    }

    fun requestDeleteSelected() {
        val items = _state.value.selectedItems
        if (items.isEmpty()) return
        _state.update { it.copy(dialog = TrashDialog.DeleteForever(items)) }
    }

    fun requestEmpty() {
        val items = _state.value.items
        if (items.isEmpty()) return
        _state.update { it.copy(dialog = TrashDialog.EmptyAll(items)) }
    }

    fun confirm() {
        val items = when (val d = _state.value.dialog) {
            is TrashDialog.DeleteForever -> d.items
            is TrashDialog.EmptyAll -> d.items
            else -> return
        }
        dismissDialog()
        enqueue(FileOperation.EmptyTrash(items))
        clearSelection()
    }

    fun dismissDialog() {
        _state.update { it.copy(dialog = null) }
    }

    fun onMessageAction(message: BrowserMessage) {
        if (message is BrowserMessage.PartlyFailed) {
            _state.update { it.copy(dialog = TrashDialog.ErrorDetails(message.kind, message.errors)) }
        }
    }

    private fun enqueue(op: FileOperation) {
        val id = operations.enqueue(op)
        mine += id
        _state.update { it.copy(working = true) }
    }

    private fun onFinished(op: OperationState) {
        if (!mine.remove(op.id)) return
        // Still busy while another trash job of this screen runs.
        _state.update { it.copy(working = operations.operations.value.any { o -> o.isActive && o.id in mine }) }
        val kind = op.operation.kind
        val message = when (op.status) {
            OperationStatus.DONE -> BrowserMessage.Done(kind, op.operation.itemCount)
            OperationStatus.FAILED ->
                if (op.errors.isNotEmpty()) BrowserMessage.PartlyFailed(kind, op.errors) else BrowserMessage.Failed(kind, op.message)
            OperationStatus.CANCELLED -> BrowserMessage.Cancelled(kind)
            else -> null
        }
        message?.let { _effects.trySend(it) }
        // A restore that failed half way leaves the trash's own list out of date.
        if (op.status != OperationStatus.DONE) refresh()
    }
}
