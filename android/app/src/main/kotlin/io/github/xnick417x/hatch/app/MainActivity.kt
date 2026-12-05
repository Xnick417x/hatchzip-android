package io.github.xnick417x.hatch.app

import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.ExtractionService
import io.github.xnick417x.hatch.files.LocalFtpService
import io.github.xnick417x.hatch.ui.theme.HatchZipTheme
import io.github.xnick417x.hatch.ui.theme.ThemeChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    // Where an intent asks the app to go, consumed by the navigation.
    private val destinations = MutableSharedFlow<AppRequest>(replay = 1, extraBufferCapacity = 8)
    private val settings = MutableStateFlow<Settings?>(null)

    // Whether to explain how to make HatchZip the default. Kept apart from [destinations], which holds only the latest request until the shell starts listening, so the hint can't push out the folder or archive it follows.
    private val defaultHint = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // The splash stays until the settings are read, so the first frame has the right theme and the right start screen.
        splash.setKeepOnScreenCondition { settings.value == null }
        val data = DataGraph.get(this)
        lifecycleScope.launch { data.settings.settings.collect { settings.value = it } }
        if (savedInstanceState == null) handle(intent)

        setContent {
            val s by settings.collectAsStateWithLifecycle()
            val current = s ?: return@setContent
            val choice = ThemeChoice(
                dark = when (current.themeMode) {
                    ThemeMode.SYSTEM -> null
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                },
                dynamicColor = current.dynamicColor,
                pureBlack = current.pureBlack,
                highContrast = if (current.highContrast) true else null,
            )
            HatchZipTheme(choice) {
                val dark = io.github.xnick417x.hatch.ui.theme.LocalResolvedTheme.current.dark
                DisposableEffect(dark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                        navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                    )
                    onDispose {}
                }
                HatchZipShell(
                    settings = current,
                    destinations = destinations,
                    appRequests = (application as HatchZipApp).requests,
                    defaultHint = defaultHint,
                    onDefaultHintClosed = { defaultHint.value = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        // Reopened from Recents, the task brings back the intent that started it; the archive it named was opened then and may be extracted and gone by now.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.getBooleanExtra(ExtractionService.EXTRA_OPEN_TASKS, false)) {
            val id = intent.getLongExtra(ExtractionService.EXTRA_TASK, -1).takeIf { it >= 0 }
            destinations.tryEmit(AppRequest.OpenTasks(id))
            return
        }
        if (intent.getBooleanExtra(LocalFtpService.EXTRA_OPEN_NETWORK, false)) {
            destinations.tryEmit(AppRequest.OpenNetwork)
            return
        }
        intent.getStringExtra(EXTRA_OPEN_FOLDER)?.let {
            // Only shared storage: another app could name Hatch's private folder here.
            if (UriResolver.isSharedPath(it)) destinations.tryEmit(AppRequest.OpenFolder(it))
            return
        }
        // Read now: Android only reports the sender of a new intent while onNewIntent runs.
        val fromSelf = referrer?.host == packageName
        if (intent.action == DownloadManager.ACTION_VIEW_DOWNLOADS) {
            lifecycleScope.launch {
                settings.first { it != null }
                destinations.tryEmit(AppRequest.OpenFolder(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path))
                offerDefaultHint(intent, fromSelf)
            }
            return
        }
        val view = intent.action == Intent.ACTION_VIEW
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri == null) {
            // A folder type with no link to the folder: matched by type, but nothing to show.
            if (view && intent.type in UriResolver.FOLDER_TYPES) {
                destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_folder_failed)))
            }
            return
        }
        lifecycleScope.launch {
            if (view) {
                // Another app asking to show a folder, by type or by a link that turns out to be one.
                val folder = withContext(Dispatchers.IO) { UriResolver.folderOf(this@MainActivity, uri) }
                if (folder != null) {
                    settings.first { it != null }
                    destinations.tryEmit(AppRequest.OpenFolder(folder))
                    offerDefaultHint(intent, fromSelf)
                    return@launch
                }
                // A sender may give only the link; Android then matched on the provider's type, which the intent does not carry. A folder must not reach the archive copy.
                val type = intent.type ?: withContext(Dispatchers.IO) { runCatching { contentResolver.getType(uri) }.getOrNull() }
                if (type in UriResolver.FOLDER_TYPES) {
                    destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_folder_failed)))
                    return@launch
                }
            }
            // Copying a shared stream can take a while; say so first. The lookup queries other apps' providers, which never happens on the main thread.
            val direct = withContext(Dispatchers.IO) { UriResolver.pathOf(this@MainActivity, uri) }
            if (direct == null) destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_copying)))
            when (val r = UriResolver.resolve(this@MainActivity, uri)) {
                is UriResolver.Resolved.Path -> {
                    open(r.path)
                    if (view) offerDefaultHint(intent, fromSelf)
                }
                is UriResolver.Resolved.Copied -> {
                    destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_copied, r.path)))
                    open(r.path)
                    if (view) offerDefaultHint(intent, fromSelf)
                }
                is UriResolver.Resolved.Failed -> destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_failed)))
            }
        }
    }

    private suspend fun open(path: String) {
        // Wait for the shell, which needs the settings to choose its start screen.
        settings.first { it != null }
        val name = path.substringAfterLast('/')
        destinations.tryEmit(
            if (Archives.canOpenAsArchive(name)) AppRequest.OpenArchive(path) else AppRequest.OpenFolder(path.substringBeforeLast('/')),
        )
    }

    // Android has no default file manager to ask for; it remembers a default per kind of file when the person taps Always. So the first time another app opens HatchZip without it being the default for what was opened, the shell explains how, once.
    private suspend fun offerDefaultHint(intent: Intent, fromSelf: Boolean) {
        val s = settings.first { it != null } ?: return
        // During onboarding the hint would sit on top of the permission steps; it waits.
        if (s.defaultAppHintShown || !s.onboardingDone) return
        if (fromSelf) return
        if (withContext(Dispatchers.IO) { opensByDefault(intent) }) return
        defaultHint.value = true
    }

    // Whether Android sends what [intent] opened straight to HatchZip. Without a default it resolves to its own chooser; with another app's default, to that app.
    private fun opensByDefault(intent: Intent): Boolean = runCatching {
        val probe = Intent(intent.action).setDataAndType(intent.data, intent.type)
        val info = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.resolveActivity(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
        }
        info?.activityInfo?.packageName == packageName
    }.getOrDefault(false)

    companion object {
        const val EXTRA_OPEN_FOLDER = "io.github.xnick417x.hatch.app.OPEN_FOLDER"
        private val LIGHT_SCRIM = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)
        private val DARK_SCRIM = Color.argb(0x80, 0x1B, 0x1B, 0x1B)
    }
}
