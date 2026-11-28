package dev.hatchzip.files

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.hatchzip.engine.EngineGraph
import dev.hatchzip.engine.ExtractionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

// Keeps copies, moves and deletes going in the background, with progress and Cancel.
class FileOperationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private var foreground = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ops = FilesGraph.get(this).operations
        if (intent?.action == ACTION_CANCEL) ops.cancel(intent.getLongExtra(EXTRA_ID, -1))
        if (!foreground) {
            createChannel(this)
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, build(ops.operations.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                foreground = true
            } catch (e: Exception) {
                stopSelf()
                return START_NOT_STICKY
            }
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HatchZip:files").apply {
                setReferenceCounted(false)
                acquire(4L * 60 * 60 * 1000)
            }
        }
        if (!started) {
            started = true
            scope.launch {
                ops.operations.sample(500).collectLatest { list ->
                    if (list.none { it.isActive }) {
                        stop()
                    } else {
                        post(build(list))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stop() {
        wakeLock?.let { if (it.isHeld) it.release() }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    @SuppressLint("MissingPermission")
    private fun post(n: Notification) {
        if (ExtractionService.canNotify(this)) NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, n)
    }

    private fun build(list: List<OperationState>): Notification {
        val current = list.firstOrNull { it.status == OperationStatus.RUNNING || it.status == OperationStatus.WAITING }
            ?: list.firstOrNull { it.isActive }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(dev.hatchzip.engine.R.drawable.ic_stat_hatchzip)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(ExtractionService.openAppIntent(this, null))
        if (current == null) return b.setContentTitle(getString(R.string.files_op_starting)).build()
        b.setContentTitle(title(this, current))
        if (current.status == OperationStatus.WAITING) {
            b.setContentText(getString(R.string.files_op_waiting))
        } else {
            val text = if (current.bytesTotal > 0) {
                "${Formatter.formatShortFileSize(this, current.bytesDone)} / ${Formatter.formatShortFileSize(this, current.bytesTotal)}"
            } else {
                "${current.itemsDone} / ${current.itemsTotal}"
            }
            b.setContentText(listOfNotNull(text, current.currentName).joinToString(" · "))
        }
        val f = current.fraction
        if (f == null) b.setProgress(0, 0, true) else b.setProgress(1000, (f * 1000).toInt(), false)
        b.addAction(
            0,
            getString(R.string.files_op_cancel),
            PendingIntent.getService(
                this,
                current.id.toInt(),
                Intent(this, FileOperationService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, current.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        return b.build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // The work itself goes on while the app runs; only the service has to go.
        stop()
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "file-operations"
        private const val NOTIFICATION_ID = 1101
        private const val ACTION_CANCEL = "dev.hatchzip.files.CANCEL"
        private const val EXTRA_ID = "dev.hatchzip.files.ID"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FileOperationService::class.java))
            } catch (e: Exception) {
                // From the background; the work still runs while the process lives.
            }
        }

        fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.files_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }

        // "Copying 3 items", for notifications and the operations list.
        fun title(context: Context, s: OperationState): String {
            val r = context.resources
            return when (val o = s.operation) {
                is FileOperation.Copy -> r.getQuantityString(R.plurals.files_op_copying, o.sources.size, o.sources.size)
                is FileOperation.Move -> r.getQuantityString(R.plurals.files_op_moving, o.sources.size, o.sources.size)
                is FileOperation.Delete -> r.getQuantityString(R.plurals.files_op_deleting, o.paths.size, o.paths.size)
                is FileOperation.Trash -> r.getQuantityString(R.plurals.files_op_trashing, o.paths.size, o.paths.size)
                is FileOperation.Restore -> r.getQuantityString(R.plurals.files_op_restoring, o.items.size, o.items.size)
                is FileOperation.EmptyTrash -> r.getString(R.string.files_op_emptying)
                is FileOperation.Compress -> r.getString(R.string.files_op_compressing, java.io.File(o.zipPath).name)
                is FileOperation.ExtractExtra -> r.getString(R.string.files_op_extracting, java.io.File(o.archivePath).name)
            }
        }
    }
}

// The file manager's objects, made once per process.
class FilesGraph private constructor(context: Context) {
    private val app = context.applicationContext
    val files: FileRepository = LocalFileRepository()
    val volumes: VolumeRepository = AndroidVolumeRepository(app)
    val appStorage = AndroidAppStorageRepository(app)
    val network = NetworkRepository()
    val localFtp = LocalFtpController(app)
    val clipboard = Clipboard()
    val trash = TrashRepository(volumes)
    val operations: OperationsRepository = LocalOperationsRepository(
        trash = trash,
        onActive = { active -> if (active) FileOperationService.start(app) },
        backend = EngineGraph.get(app).backend,
    )
    val opener = FileOpener(app)

    companion object {
        @Volatile private var instance: FilesGraph? = null

        fun get(context: Context): FilesGraph =
            instance ?: synchronized(this) { instance ?: FilesGraph(context).also { instance = it } }
    }
}
