package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileRepository
import io.github.xnick417x.hatch.files.FolderStats
import io.github.xnick417x.hatch.files.Space
import io.github.xnick417x.hatch.files.Volume
import io.github.xnick417x.hatch.files.VolumeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface HashState {
    data object Idle : HashState
    data class Running(val fraction: Float) : HashState
    data class Done(val hex: String) : HashState
    data class Failed(val message: String?) : HashState
}

internal data class PropertiesState(
    val paths: List<String>,
    // Null until read; an entry missing from it no longer exists.
    val items: List<FileItem>? = null,
    // Files, folders and bytes below the folders, counted live.
    val stats: FolderStats? = null,
    val volume: Volume? = null,
    val space: Space? = null,
    val hash: HashState = HashState.Idle,
) {
    val single: FileItem? get() = items?.singleOrNull()?.takeIf { paths.size == 1 }

    // Bytes of the files picked plus everything counted inside the folders.
    val totalBytes: Long?
        get() {
            val list = items ?: return null
            val files = list.filterNot { it.isDirectory }.sumOf { it.size }
            val hasFolders = list.any { it.isDirectory && !it.isSymlink }
            return if (hasFolders) files + (stats?.bytes ?: 0) else files
        }

    // Linked folders are never walked, so they don't keep it counting.
    val counting: Boolean get() = items?.any { it.isDirectory && !it.isSymlink } == true && stats?.done != true
}

// Properties work, owned by the ViewModel to survive rotation.
internal class PropertiesController(
    private val scope: CoroutineScope,
    private val files: FileRepository,
    private val volumes: VolumeRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<PropertiesState?>(null)
    val state: StateFlow<PropertiesState?> = _state.asStateFlow()
    private var job: Job? = null
    private var hashJob: Job? = null

    fun show(paths: List<String>) {
        close()
        if (paths.isEmpty()) return
        _state.value = PropertiesState(paths = paths)
        job = scope.launch {
            val items = paths.mapNotNull { files.stat(it) }
            val first = paths.first()
            val volume = volumes.volumeOf(first)
            // StatFs is a system call that can stall on a slow card.
            val space = withContext(io) { files.space(first) }
            _state.update { it?.copy(items = items, volume = volume, space = space) }
            val folders = items.filter { it.isDirectory && !it.isSymlink }
            if (folders.isEmpty()) return@launch
            // Each folder walked alone; the sheet shows the growing sum.
            val counted = HashMap<String, FolderStats>()
            folders.forEach { folder ->
                launch {
                    files.folderStats(folder.path).collect { s ->
                        counted[folder.path] = s
                        val total = counted.values.fold(FolderStats(done = counted.size == folders.size)) { acc, v ->
                            FolderStats(
                                files = acc.files + v.files,
                                folders = acc.folders + v.folders,
                                bytes = acc.bytes + v.bytes,
                                done = acc.done && v.done,
                                unreadable = acc.unreadable + v.unreadable,
                            )
                        }
                        _state.update { it?.copy(stats = total) }
                    }
                }
            }
        }
    }

    fun hash() {
        val target = _state.value?.single ?: return
        if (target.isDirectory || _state.value?.hash is HashState.Running) return
        _state.update { it?.copy(hash = HashState.Running(0f)) }
        hashJob = scope.launch {
            val result = files.sha256(target.path) { done, total ->
                val f = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                _state.update { s -> if (s?.hash is HashState.Running) s.copy(hash = HashState.Running(f)) else s }
            }
            _state.update { s ->
                s?.copy(hash = result.fold({ HashState.Done(it) }, { HashState.Failed(it.message) }))
            }
        }
    }

    fun close() {
        job?.cancel()
        hashJob?.cancel()
        job = null
        hashJob = null
        _state.value = null
    }
}
