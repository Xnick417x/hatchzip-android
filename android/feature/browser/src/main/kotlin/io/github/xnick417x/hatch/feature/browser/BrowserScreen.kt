package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.createSavedStateHandle
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout

// The file manager. [path] is the folder to open; [onExitRoot] is called when back is pressed at a volume's root (null lets the system handle back there). [onPathChanged] reports the active pane's folder. With [dualPane], two independent panes sit side by side, each with its own folder and selection.
@Composable
fun BrowserScreen(
    path: String,
    onOpenArchive: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: (root: String) -> Unit,
    onExitRoot: (() -> Unit)?,
    onPathChanged: (String) -> Unit = {},
    dualPane: Boolean = false,
    modifier: Modifier = Modifier,
    openRequest: Long = 0L,
) {
    val context = LocalContext.current.applicationContext
    val deps = remember(context) { BrowserDeps.from(context) }
    val layout = rememberWindowLayout()
    val snackbar = remember { SnackbarHostState() }

    val first = paneViewModel(0, path, deps)
    val second = if (dualPane) paneViewModel(1, path, deps) else null
    var focused by rememberSaveable { mutableIntStateOf(0) }
    val activeIndex = if (second == null) 0 else focused
    val active = if (activeIndex == 1 && second != null) second else first

    val firstState by first.state.collectAsStateWithLifecycle()
    val secondState = second?.state?.collectAsStateWithLifecycle()?.value

    // A folder picked elsewhere in the app opens in the pane the person is using. Each new request opens it, even when it is the folder asked for last time.
    LaunchedEffect(path, openRequest) { active.openFromOutside(path, openRequest) }

    val reportPath by rememberUpdatedState(onPathChanged)
    val activePath = if (activeIndex == 1 && secondState != null) secondState.path else firstState.path
    LaunchedEffect(activePath) { reportPath(activePath) }

    val shortHeight = layout.isShortLandscape
    if (second == null || secondState == null) {
        BrowserPane(
            vm = first,
            snackbar = snackbar,
            active = true,
            other = null,
            sidePanelAllowed = layout.isExpanded,
            shortHeight = shortHeight,
            expanded = layout.isExpanded,
            insets = ScaffoldDefaults.contentWindowInsets,
            onFocus = {},
            onOpenArchive = onOpenArchive,
            onOpenSettings = onOpenSettings,
            onOpenSearch = onOpenSearch,
            onExitRoot = onExitRoot,
            modifier = modifier,
        )
        return
    }

    Row(modifier.fillMaxSize()) {
        BrowserPane(
            vm = first,
            snackbar = snackbar,
            active = activeIndex == 0,
            other = OtherPane(secondState.path, secondState.writable) { p ->
                second.navigate(p)
                focused = 1
            },
            sidePanelAllowed = false,
            shortHeight = shortHeight,
            expanded = layout.isExpanded,
            // Each pane takes the system bar insets of its own side only.
            insets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Start),
            onFocus = { focused = 0 },
            onOpenArchive = onOpenArchive,
            onOpenSettings = onOpenSettings,
            onOpenSearch = onOpenSearch,
            onExitRoot = onExitRoot,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        VerticalDivider()
        BrowserPane(
            vm = second,
            snackbar = snackbar,
            active = activeIndex == 1,
            other = OtherPane(firstState.path, firstState.writable) { p ->
                first.navigate(p)
                focused = 0
            },
            sidePanelAllowed = false,
            shortHeight = shortHeight,
            expanded = layout.isExpanded,
            insets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End),
            onFocus = { focused = 1 },
            onOpenArchive = onOpenArchive,
            onOpenSettings = onOpenSettings,
            onOpenSearch = onOpenSearch,
            onExitRoot = onExitRoot,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun paneViewModel(id: Int, path: String, deps: BrowserDeps): BrowserViewModel =
    viewModel(key = "browser-pane-$id") { BrowserViewModel(createSavedStateHandle(), path, deps) }
