package io.github.xnick417x.hatch.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.files.Conflict
import io.github.xnick417x.hatch.files.ConflictChoice
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.OperationsRepository
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ConflictUi(
    val operationId: Long,
    val conflict: Conflict,
    // The name both items share.
    val name: String,
    // Two folders merge rather than one replacing the other.
    val merges: Boolean,
    val applyToAll: Boolean,
)

// The first operation waiting on a conflict; the rest wait their turn, as the operations run one at a time.
fun waitingConflict(operations: List<OperationState>): Pair<Long, Conflict>? =
    operations.firstNotNullOfOrNull { op ->
        op.conflict?.takeIf { op.status == OperationStatus.WAITING }?.let { op.id to it }
    }

class ConflictViewModel(private val operations: OperationsRepository) : ViewModel() {
    // Reset for each new conflict, so one "do this for all" never carries over to another operation.
    private val applyToAll = MutableStateFlow<Pair<Pair<Long, Conflict>, Boolean>?>(null)

    private val waiting = operations.operations.map(::waitingConflict).distinctUntilChanged()

    val state: StateFlow<ConflictUi?> = combine(waiting, applyToAll) { w, all ->
        w?.let { (id, conflict) ->
            ConflictUi(
                operationId = id,
                conflict = conflict,
                name = File(conflict.target).name,
                // Only a copy or move of a folder onto a folder merges; a restore replaces.
                merges = conflict.merges,
                applyToAll = all?.takeIf { it.first == w }?.second ?: false,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // The conflict for [operationId] if it is still the one waiting, so a stale tap never answers another one.
    private fun waitingFor(operationId: Long): Pair<Long, Conflict>? =
        waitingConflict(operations.operations.value)?.takeIf { it.first == operationId }

    fun setApplyToAll(operationId: Long, value: Boolean) {
        val w = waitingFor(operationId) ?: return
        applyToAll.value = w to value
    }

    // [shown] is the question on screen; a tap on an older one is ignored.
    fun choose(operationId: Long, choice: ConflictChoice, shown: Conflict? = null) {
        val w = waitingFor(operationId) ?: return
        if (shown != null && shown != w.second) return
        val all = applyToAll.value?.takeIf { it.first == w }?.second ?: false
        applyToAll.value = null
        operations.resolveIf(operationId, w.second, choice, all)
    }

    // Stops the whole operation; what was already done stays done.
    fun cancel(operationId: Long) {
        waitingFor(operationId) ?: return
        applyToAll.value = null
        operations.cancel(operationId)
    }
}
