package io.github.xnick417x.hatch.files

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface XapkInstallState {
    data object Idle : XapkInstallState
    data class Preparing(val current: Int, val total: Int, val fileName: String) : XapkInstallState
    data object PendingConfirmation : XapkInstallState
    data class Succeeded(val appName: String, val obbNote: String? = null) : XapkInstallState
    data class Failed(val message: String) : XapkInstallState
}

data class ApkInspectResult(
    val metadata: XapkPackMetadata,
    val iconPngBytes: ByteArray?,
)

object XapkInstaller {
    private val _state = MutableStateFlow<XapkInstallState>(XapkInstallState.Idle)
    val state: StateFlow<XapkInstallState> = _state.asStateFlow()
    private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var activeBundlePath: String? = null
    @Volatile private var activeAppName: String = ""
    @Volatile private var activePackageName: String? = null
    @Volatile private var pendingObbEntries: List<BundleObbEntry> = emptyList()

    fun deviceProfile(context: Context): DeviceMatchProfile {
        val dpi = context.resources.displayMetrics.densityDpi
        val lang = Locale.getDefault().language.ifBlank { "en" }
        return DeviceMatchProfile(
            abis = Build.SUPPORTED_ABIS.toList(),
            densityBucket = XapkCodec.densityBucketFor(dpi),
            language = lang,
        )
    }

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context): Boolean = runCatching {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun reset() {
        _state.value = XapkInstallState.Idle
    }

    fun readApkMetadata(context: Context, apkFile: File): ApkInspectResult {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.path, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.path, 0)
        }
        val appInfo = info?.applicationInfo?.apply {
            sourceDir = apkFile.path
            publicSourceDir = apkFile.path
        }
        val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
            ?: apkFile.nameWithoutExtension
        val pkg = info?.packageName?.takeIf { it.isNotBlank() }
            ?: "app.${apkFile.nameWithoutExtension.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), ".")}"
        val verName = info?.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
        val verCode = info?.longVersionCode ?: 1L
        val minSdk = appInfo?.minSdkVersion?.takeIf { it > 0 } ?: 21
        val targetSdk = appInfo?.targetSdkVersion?.takeIf { it > 0 } ?: 35
        val iconBytes = appInfo?.let { loadIconPng(pm, it) }
        return ApkInspectResult(
            metadata = XapkPackMetadata(
                appName = label,
                packageName = pkg,
                versionName = verName,
                versionCode = verCode,
                minSdk = minSdk,
                targetSdk = targetSdk,
            ),
            iconPngBytes = iconBytes,
        )
    }

    private fun loadIconPng(pm: PackageManager, appInfo: android.content.pm.ApplicationInfo): ByteArray? = runCatching {
        val drawable = pm.getApplicationIcon(appInfo)
        val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
            drawable.bitmap
        } else {
            val w = drawable.intrinsicWidth.coerceIn(48, 256)
            val h = drawable.intrinsicHeight.coerceIn(48, 256)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
            }
        }
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            out.toByteArray()
        }
    }.getOrNull()

    suspend fun install(
        context: Context,
        bundle: PackageBundleInfo,
        selectedApkEntries: Set<String>,
        selectedObbEntries: Set<String>,
    ) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val apksToInstall = bundle.apks.filter { it.entryPath in selectedApkEntries }
        if (apksToInstall.isEmpty()) {
            _state.value = XapkInstallState.Failed("Select at least one APK split to install.")
            return@withContext
        }
        val obbsToCopy = bundle.obbs.filter { it.entryPath in selectedObbEntries }
        activeBundlePath = bundle.filePath
        activeAppName = bundle.appName
        activePackageName = bundle.packageName
        pendingObbEntries = obbsToCopy

        val installer = app.packageManager.packageInstaller
        var sessionId = -1
        try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                val totalBytes = apksToInstall.sumOf { it.sizeBytes }
                if (totalBytes > 0L) setSize(totalBytes)
                bundle.packageName?.let { setAppPackageName(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }
            sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            session.use { s ->
                val buf = ByteArray(256 * 1024)
                ZipFile(File(bundle.filePath)).use { zip ->
                    apksToInstall.forEachIndexed { index, apk ->
                        _state.value = XapkInstallState.Preparing(index + 1, apksToInstall.size, apk.fileName)
                        val zipEntry = zip.getEntry(apk.entryPath)
                            ?: throw IOException("Missing APK entry: ${apk.fileName}")
                        val sizeBytes = zipEntry.size.takeIf { it > 0L } ?: -1L
                        val splitName = "${index}_${apk.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                        s.openWrite(splitName, 0, sizeBytes).use { out ->
                            zip.getInputStream(zipEntry).use { input ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                }
                            }
                            s.fsync(out)
                        }
                    }
                }
                _state.value = XapkInstallState.PendingConfirmation
                val callbackIntent = Intent(app, XapkInstallReceiver::class.java).apply {
                    action = ACTION_INSTALL_RESULT
                    putExtra(EXTRA_SESSION_ID, sessionId)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                val pending = PendingIntent.getBroadcast(app, sessionId, callbackIntent, flags)
                s.commit(pending.intentSender)
            }
        } catch (e: CancellationException) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            throw e
        } catch (e: Exception) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            _state.value = XapkInstallState.Failed(e.message ?: "Could not start package installation.")
        }
    }

    internal fun onInstallResult(context: Context, intent: Intent, pendingResult: BroadcastReceiver.PendingResult? = null) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                        .onFailure { _state.value = XapkInstallState.Failed(it.message ?: "Could not open system installer.") }
                } else {
                    _state.value = XapkInstallState.Failed("System installer prompt was unavailable.")
                }
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val appLabel = activeAppName.ifBlank { "App" }
                if (pendingObbEntries.isEmpty()) {
                    _state.value = XapkInstallState.Succeeded(appLabel, null)
                    pendingResult?.finish()
                } else {
                    receiverScope.launch {
                        try {
                            val obbNote = tryInstallPendingObbs()
                            _state.value = XapkInstallState.Succeeded(appLabel, obbNote)
                        } finally {
                            pendingResult?.finish()
                        }
                    }
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _state.value = XapkInstallState.Failed("Installation was cancelled.")
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                _state.value = XapkInstallState.Failed("Conflicts with an existing app (different signature or newer version installed).")
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                _state.value = XapkInstallState.Failed("This package is incompatible with this device (CPU ABI or Android version).")
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_INVALID -> {
                _state.value = XapkInstallState.Failed("The bundle contains an invalid or corrupted APK.")
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                _state.value = XapkInstallState.Failed("Not enough free storage space to install.")
                pendingResult?.finish()
            }
            else -> {
                _state.value = XapkInstallState.Failed(rawMessage?.takeIf { it.isNotBlank() } ?: "Installation failed (status $status).")
                pendingResult?.finish()
            }
        }
    }

    private fun tryInstallPendingObbs(): String? {
        val bundlePath = activeBundlePath ?: return null
        val obbs = pendingObbEntries
        pendingObbEntries = emptyList()
        if (obbs.isEmpty()) return null
        val externalRoot = Environment.getExternalStorageDirectory()
        var copied = 0
        var failed = 0
        runCatching {
            ZipFile(File(bundlePath)).use { zip ->
                val buf = ByteArray(256 * 1024)
                for (obb in obbs) {
                    val dest = resolveObbTarget(externalRoot, obb, activePackageName)
                    val entry = zip.getEntry(obb.entryPath) ?: continue
                    val ok = runCatching {
                        dest.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input ->
                            FileOutputStream(dest).use { out ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                        true
                    }.getOrDefault(false)
                    if (ok) copied++ else failed++
                }
            }
        }.onFailure {
            failed = obbs.size
        }
        return when {
            failed == 0 && copied > 0 -> "Copied $copied OBB expansion file(s)."
            failed > 0 -> "App installed, but Android restricted writing OBB files to Android/obb. Use Extract to unpack them manually."
            else -> null
        }
    }

    private fun resolveObbTarget(externalRoot: File, obb: BundleObbEntry, pkg: String?): File {
        val clean = obb.installPath.replace('\\', '/').trimStart('/')
        return if (clean.startsWith("Android/obb/", ignoreCase = true) && !clean.contains("..")) {
            File(externalRoot, clean)
        } else {
            val folder = pkg?.takeIf { it.isNotBlank() } ?: "unknown"
            File(externalRoot, "Android/obb/$folder/${obb.fileName}")
        }
    }

    internal const val ACTION_INSTALL_RESULT = "io.github.xnick417x.hatch.action.XAPK_INSTALL_RESULT"
    private const val EXTRA_SESSION_ID = "session_id"
}

class XapkInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != XapkInstaller.ACTION_INSTALL_RESULT) return
        val pending = goAsync()
        XapkInstaller.onInstallResult(context.applicationContext, intent, pending)
    }
}
