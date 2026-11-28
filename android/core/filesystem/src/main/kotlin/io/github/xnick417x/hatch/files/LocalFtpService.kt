package io.github.xnick417x.hatch.files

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
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.xnick417x.hatch.engine.ExtractionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Coordinates starting and stopping the local Wi-Fi FTP foreground service.
class LocalFtpController(private val context: Context) {
    private val _status = MutableStateFlow(LocalFtpStatus())
    val status: StateFlow<LocalFtpStatus> = _status.asStateFlow()

    @Volatile internal var pendingConfig: LocalFtpConfig = LocalFtpConfig()

    fun start(config: LocalFtpConfig) {
        pendingConfig = config
        val intent = Intent(context, LocalFtpService::class.java).setAction(LocalFtpService.ACTION_START)
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure { err ->
                _status.value = LocalFtpStatus(
                    running = false,
                    port = config.port,
                    error = err.message ?: "Could not start FTP service.",
                )
            }
    }

    fun stop() {
        val intent = Intent(context, LocalFtpService::class.java).setAction(LocalFtpService.ACTION_STOP)
        runCatching { context.startService(intent) }
    }

    internal fun updateStatus(status: LocalFtpStatus) {
        _status.value = status
    }
}

// Foreground service keeping the local Wi-Fi FTP server alive with a persistent Stop action.
class LocalFtpService : Service() {
    private var server: LocalFtpServer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = FilesGraph.get(this).localFtp
        if (intent?.action == ACTION_STOP) {
            stopServer(controller)
            return START_NOT_STICKY
        }
        val config = controller.pendingConfig
        createChannel(this)
        server?.stop()
        val ftp = LocalFtpServer(config) { status ->
            controller.updateStatus(status)
            if (status.running) postNotification(buildNotification(status))
        }
        val started = ftp.start()
        if (started.isFailure) {
            stopSelf()
            return START_NOT_STICKY
        }
        server = ftp
        val initial = started.getOrThrow()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(initial),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (_: Exception) {
            stopServer(controller)
            return START_NOT_STICKY
        }
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HatchZip:localftp").apply {
            setReferenceCounted(false)
            acquire(6L * 60 * 60 * 1000)
        }
        return START_STICKY
    }

    private fun stopServer(controller: LocalFtpController) {
        server?.stop()
        server = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        controller.updateStatus(LocalFtpStatus(running = false, port = controller.pendingConfig.port))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopServer(FilesGraph.get(this).localFtp)
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(notification: Notification) {
        if (ExtractionService.canNotify(this)) {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(status: LocalFtpStatus): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            NOTIFICATION_ID,
            Intent(this, LocalFtpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(io.github.xnick417x.hatch.engine.R.drawable.ic_stat_hatchzip)
            .setContentTitle(getString(R.string.files_ftp_notif_title))
            .setContentText(status.url ?: getString(R.string.files_ftp_notif_running))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(ExtractionService.openAppIntent(this, null))
            .addAction(0, getString(R.string.files_ftp_notif_stop), stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL = "local-ftp-server"
        const val ACTION_START = "io.github.xnick417x.hatch.files.FTP_START"
        const val ACTION_STOP = "io.github.xnick417x.hatch.files.FTP_STOP"
        private const val NOTIFICATION_ID = 1102

        fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.files_ftp_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }
    }
}
