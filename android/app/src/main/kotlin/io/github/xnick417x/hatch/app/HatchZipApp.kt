package io.github.xnick417x.hatch.app

import android.app.Application
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.engine.EngineTaskRepository
import io.github.xnick417x.hatch.engine.ExtractionService
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.StorageAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class HatchZipApp : Application(), SingletonImageLoader.Factory {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Things the app shell should do on its own, such as opening a finished extraction's folder.
    private val _requests = MutableSharedFlow<AppRequest>(extraBufferCapacity = 8)
    val requests: SharedFlow<AppRequest> = _requests.asSharedFlow()

    override fun onCreate() {
        super.onCreate()
        // Debug builds keep the report of a freeze or crash from the last run in Download/Hatch-debug-logs.
        Thread { DebugExitLog.saveNewReports(this) }.start()
        val engine = EngineGraph.get(this)
        val files = FilesGraph.get(this)
        val data = DataGraph.get(this)

        // Keeps saved network servers accessible to the filesystem graph and folder picker.
        val cachedServers = java.util.concurrent.atomic.AtomicReference<List<io.github.xnick417x.hatch.files.NetworkServer>>(emptyList())
        files.network.serversProvider = { cachedServers.get() }
        scope.launch {
            data.networkServers.servers.collect { cachedServers.set(it) }
        }

        // Nothing may copy over, move or delete an archive while it is being extracted, or the folder it is extracting into; and no extraction starts on what a copy, move or delete is working on.
        files.operations.busy = { touched ->
            engine.tasks.tasks.value.any { t -> t.phase.isActive && Busy.touches(t, touched) }
        }
        (engine.tasks as? EngineTaskRepository)?.fileBusy = { task ->
            files.operations.activePaths().any { Busy.touches(task, it) }
        }

        scope.launch {
            engine.tasks.finished.collect { event ->
                val t = event.task
                if (t.phase == TaskPhase.EXTRACTED && t.output != null && io.github.xnick417x.hatch.engine.OpenWhenDone.take(t.request.archive, data.settings.settings.first().openWhenDone)) {
                    _requests.emit(AppRequest.OpenFolder(t.output!!))
                }
            }
        }

        // The trash keeps things for the chosen number of days, then lets them go.
        scope.launch {
            if (!StorageAccess.hasAllFilesAccess()) return@launch
            val days = data.settings.settings.first().trashDays
            files.trash.refresh()
            val old = files.trash.expired(days)
            if (old.isNotEmpty()) files.operations.enqueue(FileOperation.EmptyTrash(old))
        }

        publishShortcuts()
    }

    private fun publishShortcuts() {
        runCatching {
            // Shortcuts return to the open Hatch screen rather than starting a second one over a viewer.
            val launch = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val downloads = ShortcutInfoCompat.Builder(this, "downloads")
                .setShortLabel(getString(R.string.app_shortcut_downloads))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_launcher_foreground))
                .setIntent(Intent(launch).putExtra(MainActivity.EXTRA_OPEN_FOLDER, StorageAccess.internalRoot + "/Download"))
                .build()
            val tasks = ShortcutInfoCompat.Builder(this, "tasks")
                .setShortLabel(getString(R.string.app_shortcut_tasks))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_launcher_foreground))
                .setIntent(Intent(launch).putExtra(ExtractionService.EXTRA_OPEN_TASKS, true))
                .build()
            ShortcutManagerCompat.setDynamicShortcuts(this, listOf(downloads, tasks))
        }
    }

    internal fun request(r: AppRequest) {
        _requests.tryEmit(r)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}

sealed interface AppRequest {
    data class OpenFolder(val path: String) : AppRequest
    data class OpenArchive(val path: String) : AppRequest
    data class OpenTasks(val highlight: Long?) : AppRequest
    data object OpenNetwork : AppRequest
    data class Message(val text: String) : AppRequest
}
