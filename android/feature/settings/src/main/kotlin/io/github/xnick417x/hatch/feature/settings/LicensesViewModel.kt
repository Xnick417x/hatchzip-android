package io.github.xnick417x.hatch.feature.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LicenseSection(val text: LicenseText, val body: String)

sealed interface LicenseDocument {
    data object None : LicenseDocument
    data object Loading : LicenseDocument
    data class Loaded(val sections: List<LicenseSection>) : LicenseDocument
    data object Failed : LicenseDocument
}

data class LicensesUiState(
    val loading: Boolean = true,
    val entries: List<LicenseEntry> = emptyList(),
    val selectedId: String? = null,
    val document: LicenseDocument = LicenseDocument.None,
) {
    val selected: LicenseEntry? get() = entries.firstOrNull { it.id == selectedId }
}

class LicensesViewModel(
    private val texts: LicenseTexts,
    private val rarIncluded: suspend () -> Boolean,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val _state = MutableStateFlow(LicensesUiState(selectedId = savedState[KEY_SELECTED]))
    val state: StateFlow<LicensesUiState> = _state.asStateFlow()

    private var loader: Job? = null

    init {
        viewModelScope.launch {
            val rar = runCatching { rarIncluded() }.getOrElse { e ->
                if (e is CancellationException) throw e
                false
            }
            val entries = Licenses.visible(rar)
            _state.update { it.copy(loading = false, entries = entries) }
            // An entry restored after process death may no longer be listed, such as UnRAR when the engine failed to load.
            val restored = _state.value.selectedId
            if (restored != null && entries.none { it.id == restored }) close() else if (restored != null) load()
        }
    }

    fun select(id: String) {
        if (id == _state.value.selectedId && _state.value.document is LicenseDocument.Loaded) return
        savedState[KEY_SELECTED] = id
        _state.update { it.copy(selectedId = id) }
        if (!_state.value.loading) load()
    }

    fun close() {
        loader?.cancel()
        savedState[KEY_SELECTED] = null
        _state.update { it.copy(selectedId = null, document = LicenseDocument.None) }
    }

    fun retry() = load()

    private fun load() {
        val entry = _state.value.selected ?: return
        loader?.cancel()
        _state.update { it.copy(document = LicenseDocument.Loading) }
        loader = viewModelScope.launch {
            val document = try {
                LicenseDocument.Loaded(entry.texts.map { LicenseSection(it, Licenses.body(entry, it, texts.read(it))) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LicenseDocument.Failed
            }
            _state.update { if (it.selectedId == entry.id) it.copy(document = document) else it }
        }
    }

    private companion object {
        const val KEY_SELECTED = "selected"
    }
}
