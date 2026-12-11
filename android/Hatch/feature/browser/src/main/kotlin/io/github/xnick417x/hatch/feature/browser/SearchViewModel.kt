package io.github.xnick417x.hatch.feature.browser

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.data.SettingsRepository
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class SearchUiState(
    val root: String,
    val query: String = "",
    val results: List<FileItem> = emptyList(),
    val searching: Boolean = false,
    // The search ran to the end, so an empty list means nothing matched.
    val done: Boolean = false,
    val limit: Int = SearchViewModel.LIMIT,
) {
    val limitReached: Boolean get() = results.size >= limit
}

internal sealed interface SearchEffect {
    data class OpenFolder(val path: String) : SearchEffect
    data class OpenArchive(val path: String) : SearchEffect
    data class Show(val message: BrowserMessage) : SearchEffect
}

internal class SearchViewModel(
    private val handle: SavedStateHandle,
    root: String,
    private val files: FileRepository,
    private val settings: SettingsRepository,
    private val places: PlacesRepository,
    private val launcher: FileLauncher,
    private val engineAvailable: Boolean,
) : ViewModel() {
    private val query: StateFlow<String> = handle.getStateFlow(KEY_QUERY, "")
    private val _state = MutableStateFlow(SearchUiState(root = root, query = query.value))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private val _effects = Channel<SearchEffect>(Channel.BUFFERED)
    val effects: Flow<SearchEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            val hidden = settings.settings.map { it.showHidden }.distinctUntilChanged()
            combine(query.map { it.trim() }.distinctUntilChanged(), hidden) { q, h -> q to h }
                .distinctUntilChanged()
                // A new query cancels the search still running for the old one.
                .collectLatest { (q, h) -> search(root, q, h) }
        }
    }

    private suspend fun search(root: String, q: String, showHidden: Boolean) {
        if (q.isEmpty()) {
            _state.update { it.copy(results = emptyList(), searching = false, done = false) }
            return
        }
        _state.update { it.copy(searching = true, done = false) }
        delay(DEBOUNCE_MS)
        _state.update { it.copy(results = emptyList()) }
        val found = ArrayList<FileItem>()
        // Shown in batches every 150 ms or so.
        var lastShown = 0L
        files.search(root, q, showHidden, LIMIT).collect { item ->
            found += item
            val now = System.nanoTime()
            if (found.size <= 20 || now - lastShown >= 150_000_000L) {
                lastShown = now
                _state.update { it.copy(results = found.toList()) }
            }
        }
        _state.update { it.copy(results = found.toList(), searching = false, done = true) }
    }

    fun setQuery(text: String) {
        handle[KEY_QUERY] = text
        _state.update { it.copy(query = text) }
    }

    fun open(item: FileItem) {
        when {
            item.isDirectory -> _effects.trySend(SearchEffect.OpenFolder(item.path))
            item.isArchive && engineAvailable -> {
                viewModelScope.launch { places.recordRecent(item.path, isArchive = true) }
                _effects.trySend(SearchEffect.OpenArchive(item.path))
            }
            !launcher.open(item.path) -> _effects.trySend(SearchEffect.Show(BrowserMessage.NoAppToOpen(item.path)))
            else -> viewModelScope.launch { places.recordOpenedFile(item.path) }
        }
    }

    fun onMessageAction(message: BrowserMessage) {
        if (message is BrowserMessage.NoAppToOpen) launcher.openWith(message.path, "*/*")
    }

    companion object {
        const val KEY_QUERY = "search_query"
        const val DEBOUNCE_MS = 300L
        const val LIMIT = 2000
    }
}
