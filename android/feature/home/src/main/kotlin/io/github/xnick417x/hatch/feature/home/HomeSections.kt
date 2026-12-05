package io.github.xnick417x.hatch.feature.home

import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.Recent
import io.github.xnick417x.hatch.engine.JournalRecord
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.StandardFolder
import io.github.xnick417x.hatch.files.Volume
import io.github.xnick417x.hatch.files.VolumeKind

// What [buildHomeState] reads; one snapshot of every source the screen combines.
internal data class HomeInputs(
    val bookmarks: List<Bookmark>,
    val recents: List<Recent>,
    // Paths checked so far. A path not in here is assumed to exist until the check comes back.
    val exists: Map<String, Boolean>,
    // Journals read so far for recent archives; null values mean "not half extracted".
    val journals: Map<String, JournalRecord?>,
    // Without all files access a check can't tell "gone" from "not allowed", so nothing is flagged.
    val hasAccess: Boolean,
    val tasks: List<TaskState>,
    val operations: List<OperationState>,
    val volumes: List<Volume>,
    val folders: List<StandardFolder>,
    val trashCount: Int,
    val dialog: HomeDialog?,
    val refreshing: Boolean,
    val engineAvailable: Boolean,
    val engineProblem: String?,
    val localAppStorageEnabled: Boolean = false,
    val appStorages: List<AppStorageProvider> = emptyList(),
    val showNetworkServersOnHome: Boolean = false,
    val networkServers: List<NetworkServer> = emptyList(),
)

internal fun buildHomeState(input: HomeInputs): HomeUiState {
    fun missing(path: String) = input.hasAccess && input.exists[path] == false
    return HomeUiState(
        loading = false,
        refreshing = input.refreshing,
        engineAvailable = input.engineAvailable,
        engineProblem = input.engineProblem,
        activeWork = activeWork(input.tasks, input.operations),
        continueTasks = continueTasks(input.tasks, input.volumes),
        halfExtracted = halfExtracted(input.recents, input.journals, input.tasks, input.volumes, ::missing),
        storageLoading = input.volumes.isEmpty(),
        volumes = storageVolumes(input.volumes),
        localAppStorageEnabled = input.localAppStorageEnabled,
        appStorages = input.appStorages,
        showNetworkServersOnHome = input.showNetworkServersOnHome,
        networkServers = input.networkServers,
        quickAccess = quickAccess(input.folders, input.trashCount),
        bookmarks = bookmarkEntries(input.bookmarks, input.volumes, ::missing, input.networkServers, input.appStorages),
        recents = recentEntries(input.recents, input.volumes, ::missing),
        dialog = input.dialog,
    )
}

// Volumes worth a card. The system root only shows when nothing else was found.
internal fun storageVolumes(volumes: List<Volume>): List<Volume> {
    val real = volumes.filter { it.kind != VolumeKind.SYSTEM }
    return real.ifEmpty { volumes }
}

// The running item goes first, whether a task or a file operation, since that is what the progress bar should follow. Queued items only count as "more".
internal fun activeWork(tasks: List<TaskState>, operations: List<OperationState>): ActiveWork? {
    val activeTasks = tasks.filter { it.phase.isActive }
    val activeOps = operations.filter { it.isActive }
    val total = activeTasks.size + activeOps.size
    if (total == 0) return null
    val runningTask = activeTasks.firstOrNull { it.phase.isRunning }
    val runningOp = activeOps.firstOrNull { it.status != OperationStatus.QUEUED }
    val current = when {
        runningTask != null -> runningTask.toWork()
        runningOp != null -> runningOp.toWork()
        activeTasks.isNotEmpty() -> activeTasks.first().toWork()
        else -> activeOps.first().toWork()
    }
    return ActiveWork(current, more = total - 1)
}

private fun TaskState.toWork() = WorkItem.Task(name = name, kind = kind, phase = phase, fraction = fraction)

private fun OperationState.toWork(): WorkItem.Operation {
    val (type, count) = when (val o = operation) {
        is FileOperation.Copy -> OperationType.COPY to o.sources.size
        is FileOperation.Move -> OperationType.MOVE to o.sources.size
        is FileOperation.Delete -> OperationType.DELETE to o.paths.size
        is FileOperation.Trash -> OperationType.TRASH to o.paths.size
        is FileOperation.Restore -> OperationType.RESTORE to o.items.size
        is FileOperation.EmptyTrash -> OperationType.EMPTY_TRASH to o.items.size
        is FileOperation.Compress -> OperationType.COMPRESS to o.sources.size
        is FileOperation.ExtractExtra -> OperationType.EXTRACT to 1
    }
    return WorkItem.Operation(type = type, count = count, status = status, currentName = currentName, fraction = fraction)
}

// Extractions that stopped and can carry on. A failure only counts when the engine kept its journal: without one, running it again starts over, which is not "continue".
internal fun continueTasks(tasks: List<TaskState>, volumes: List<Volume>): List<ResumableTask> =
    tasks.asSequence()
        .filter { it.kind == TaskKind.EXTRACT && it.canResume }
        .filter { it.phase != TaskPhase.FAILED || it.resumable }
        .sortedByDescending { it.finishedAt ?: it.createdAt }
        .map { t ->
            val status = when (t.phase) {
                TaskPhase.NO_SPACE -> ResumeStatus.NO_SPACE
                TaskPhase.FAILED -> ResumeStatus.FAILED
                else -> if (t.interrupted) ResumeStatus.INTERRUPTED else ResumeStatus.PAUSED
            }
            val output = t.output ?: (t.request as? TaskRequest.Extract)?.output
            ResumableTask(
                id = t.id,
                name = t.name,
                archive = t.request.archive,
                status = status,
                output = output?.let { displayPath(it, volumes) },
                bytesDone = t.bytesDone,
                bytesTotal = t.bytesTotal,
                canRestore = t.canRestore,
                message = t.message,
            )
        }
        .toList()

internal fun halfExtracted(
    recents: List<Recent>,
    journals: Map<String, JournalRecord?>,
    tasks: List<TaskState>,
    volumes: List<Volume>,
    missing: (String) -> Boolean,
): List<HalfExtracted> {
    // Any task for the archive already shows it, in the continue list or the active card.
    val known = tasks.mapTo(HashSet()) { it.request.archive }
    return recents.asSequence()
        .filter { it.isArchive && it.path !in known && !missing(it.path) }
        .mapNotNull { r ->
            val record = journals[r.path] ?: return@mapNotNull null
            HalfExtracted(
                path = r.path,
                name = nameOf(r.path),
                output = displayPath(record.output, volumes),
                totalSize = record.totalSize,
                format = record.format,
            )
        }
        .toList()
}

internal fun quickAccess(folders: List<StandardFolder>, trashCount: Int): List<QuickTile> =
    folders.map { QuickTile.Folder(it.id, it.path) } + QuickTile.Trash(trashCount) + QuickTile.System(SYSTEM_ROOT)

internal fun bookmarkEntries(
    bookmarks: List<Bookmark>,
    volumes: List<Volume>,
    missing: (String) -> Boolean,
    servers: List<NetworkServer> = emptyList(),
    appStorages: List<AppStorageProvider> = emptyList(),
): List<BookmarkEntry> = bookmarks.mapIndexed { i, b ->
    val serverId = b.serverId
    val treeUri = b.treeUri
    val server = serverId?.let { id -> servers.firstOrNull { it.id == id } }
    BookmarkEntry(
        path = b.path,
        label = b.label.ifBlank { nameOf(b.path) },
        isFile = b.isFile,
        previewPath = b.path.takeIf { b.isFile && b.isLocal },
        previewDocument = if (b.isFile && treeUri != null) b.safTrail?.lastOrNull()?.let { treeUri to it.documentId } else null,
        fileName = when {
            serverId != null -> nameOf(b.remotePath ?: "/")
            treeUri != null -> b.safTrail?.lastOrNull()?.name.orEmpty()
            else -> nameOf(b.path)
        },
        kind = when {
            serverId != null -> BookmarkKind.SERVER
            treeUri != null -> BookmarkKind.APP_STORAGE
            else -> BookmarkKind.LOCAL
        },
        // A file's row shows the folder it is in; its name is the label.
        location = when {
            serverId != null -> (server?.displayName.orEmpty()) + (b.remotePath ?: "/").let { if (b.isFile) parentOf(it) else it }
            treeUri != null -> listOfNotNull(b.appLabel).plus(b.safTrail.orEmpty().drop(1).let { if (b.isFile) it.dropLast(1) else it }.map { it.name }).joinToString("/")
            b.isFile -> displayPath(parentOf(b.path), volumes)
            else -> displayPath(b.path, volumes)
        },
        // A server or App Storage bookmark is gone once its server or granted folder is; while those lists are still empty nothing is flagged.
        missing = when {
            serverId != null -> servers.isNotEmpty() && server == null
            treeUri != null -> (appStorages.isNotEmpty() && appStorages.none { it.treeUri == treeUri }) || missing(b.path)
            else -> missing(b.path)
        },
        canMoveUp = i > 0,
        canMoveDown = i < bookmarks.lastIndex,
    )
}

internal fun recentEntries(
    recents: List<Recent>,
    volumes: List<Volume>,
    missing: (String) -> Boolean,
): List<RecentEntry> = recents.sortedByDescending { it.openedAt }.map { r ->
    RecentEntry(
        path = r.path,
        name = nameOf(r.path),
        location = displayPath(parentOf(r.path), volumes),
        isArchive = r.isArchive,
        openedAt = r.openedAt,
        missing = missing(r.path),
    )
}

// A path with its volume's root swapped for the volume's name, so people see "Internal storage/Download" rather than "/storage/emulated/0/Download".
internal fun displayPath(path: String, volumes: List<Volume>): String {
    val volume = volumes
        .filter { it.kind != VolumeKind.SYSTEM }
        .filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }
        .maxByOrNull { it.path.length }
        ?: return path
    val rest = path.removePrefix(volume.path).trim('/')
    return if (rest.isEmpty()) volume.label else "${volume.label}/$rest"
}

// Android paths always use "/", where java.io.File would use the separator of whatever machine runs the tests.
internal fun nameOf(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

internal fun parentOf(path: String): String {
    val trimmed = path.trimEnd('/')
    val slash = trimmed.lastIndexOf('/')
    return if (slash <= 0) "/" else trimmed.substring(0, slash)
}

// Which sections go where. [columns] is how many columns of at least the minimum width fit; the caller works it out from the real width, so a narrow "expanded" window still gets readable columns.
internal fun homeArrangement(
    columns: Int,
    hasActive: Boolean,
    hasContinue: Boolean,
    hasAppStorage: Boolean = false,
): HomeArrangement {
    val active = listOfNotNull(HomeSection.ACTIVE.takeIf { hasActive })
    val resume = listOfNotNull(HomeSection.CONTINUE.takeIf { hasContinue })
    val storageBlock = listOfNotNull(
        HomeSection.STORAGE,
        HomeSection.APP_STORAGE.takeIf { hasAppStorage },
        HomeSection.QUICK_ACCESS,
    )
    return when {
        columns <= 1 -> HomeArrangement(
            top = emptyList(),
            columns = listOf(active + resume + storageBlock + listOf(HomeSection.BOOKMARKS, HomeSection.RECENT)),
        )
        columns == 2 -> HomeArrangement(
            top = active,
            columns = listOf(
                resume + storageBlock,
                listOf(HomeSection.BOOKMARKS, HomeSection.RECENT),
            ),
        )
        hasActive || hasContinue -> HomeArrangement(
            top = emptyList(),
            columns = listOf(
                storageBlock,
                active + resume,
                listOf(HomeSection.BOOKMARKS, HomeSection.RECENT),
            ),
        )
        else -> HomeArrangement(
            top = emptyList(),
            columns = listOf(
                storageBlock,
                listOf(HomeSection.BOOKMARKS),
                listOf(HomeSection.RECENT),
            ),
        )
    }
}

internal const val SYSTEM_ROOT = "/"
