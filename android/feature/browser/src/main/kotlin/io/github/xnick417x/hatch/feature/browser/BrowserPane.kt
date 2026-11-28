package io.github.xnick417x.hatch.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.ui.components.LoadingPane
import kotlinx.coroutines.launch

// What a pane knows about the pane beside it, in dual pane.
internal class OtherPane(val path: String, val writable: Boolean, val open: (String) -> Unit)

// Wires a [BrowserViewModel] to the stateless pane and routes its events.
@Composable
internal fun BrowserPane(
    vm: BrowserViewModel,
    snackbar: SnackbarHostState,
    active: Boolean,
    other: OtherPane?,
    sidePanelAllowed: Boolean,
    shortHeight: Boolean,
    expanded: Boolean,
    insets: WindowInsets,
    onFocus: () -> Unit,
    onOpenArchive: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onExitRoot: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val properties by vm.properties.state.collectAsStateWithLifecycle()
    val res = LocalContext.current.resources
    val openArchive by rememberUpdatedState(onOpenArchive)
    val openSettings by rememberUpdatedState(onOpenSettings)
    val openSearch by rememberUpdatedState(onOpenSearch)
    val focusPane by rememberUpdatedState(onFocus)
    val otherPane by rememberUpdatedState(other)
    val current by rememberUpdatedState(state)
    val editorTarget = remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val mediaTarget = remember { mutableStateOf<Pair<List<MediaEntry>, Int>?>(null) }

    LaunchedEffect(vm, snackbar) {
        vm.effects.collect { effect ->
            when (effect) {
                is BrowserEffect.OpenArchive -> openArchive(effect.path)
                is BrowserEffect.OpenEditor -> editorTarget.value = effect.path to effect.htmlPreview
                is BrowserEffect.OpenMedia -> mediaTarget.value = effect.items to effect.index
                is BrowserEffect.Show -> launch {
                    val text = messageText(res, effect.message)
                    val result = snackbar.showSnackbar(
                        message = text.text,
                        actionLabel = text.action,
                        withDismissAction = text.action != null,
                        duration = if (text.action != null) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) vm.onMessageAction(effect.message)
                }
            }
        }
    }

    // The first resume is the screen opening, which already lists the folder.
    val resumed = remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (resumed.value) vm.refresh(silent = true)
        resumed.value = true
    }

    BackHandler(enabled = active && (state.selecting || state.canGoUp || state.dialog is BrowserDialog.Properties || onExitRoot != null)) {
        if (!vm.back()) onExitRoot?.invoke()
    }

    // Each folder gets its own scroll state, seeded from where it was left, so climbing back up lands where the person was.
    val listState = remember(state.path) { vm.scrollFor(state.path).let { LazyListState(it.index, it.offset) } }
    val gridState = remember(state.path) { vm.scrollFor(state.path).let { LazyGridState(it.index, it.offset) } }
    val grid = state.settings.viewMode == ViewMode.GRID
    DisposableEffect(state.path, grid) {
        val p = state.path
        onDispose {
            val position = if (grid) {
                ScrollPosition(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
            } else {
                ScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            }
            vm.saveScroll(p, position)
        }
    }

    val compressFallback = stringResource(R.string.browser_compress_fallback)
    val newFolderName = stringResource(R.string.browser_new_folder_default)
    val newFileName = stringResource(R.string.browser_new_file_default)
    // One lambda for the pane's life, reading the latest state when called, so rows don't all recompose each time anything in the state changes.
    val onEvent: (PaneEvent) -> Unit = remember(vm, compressFallback, newFolderName, newFileName) {
        { event ->
            when (event) {
                is PaneEvent.Open -> vm.open(event.item)
                is PaneEvent.LongPress -> vm.longPress(event.path)
                is PaneEvent.Navigate -> vm.navigate(event.path)
                PaneEvent.GoUp -> vm.goUp()
                PaneEvent.Refresh -> vm.refresh()
                PaneEvent.Retry -> vm.retry()
                PaneEvent.Search -> openSearch(current.path)
                PaneEvent.Settings -> openSettings()
                is PaneEvent.SetViewMode -> vm.setViewMode(event.mode)
                is PaneEvent.SetSort -> vm.setSort(event.order)
                is PaneEvent.SetShowHidden -> vm.setShowHidden(event.show)
                PaneEvent.SelectAll -> vm.selectAll()
                PaneEvent.InvertSelection -> vm.invertSelection()
                PaneEvent.ClearSelection -> vm.clearSelection()
                is PaneEvent.Act -> act(vm, event.action, event.paths, otherPane, compressFallback)
                PaneEvent.Paste -> vm.paste()
                PaneEvent.ClearClipboard -> vm.clearClipboard()
                is PaneEvent.New -> vm.requestNew(event.folder, if (event.folder) newFolderName else newFileName)
                PaneEvent.BookmarkFolder -> vm.bookmark(current.path)
                PaneEvent.FolderProperties -> vm.showProperties(listOf(current.path))
                is PaneEvent.CancelOperation -> vm.cancelOperation(event.id)
                PaneEvent.Revealed -> vm.revealed()
                PaneEvent.Focus -> focusPane()
                PaneEvent.DismissDialog -> vm.dismissDialog()
                is PaneEvent.ConfirmDelete -> vm.confirmDelete(event.permanent)
                is PaneEvent.Create -> vm.create(event.name, event.folder)
                is PaneEvent.Rename -> vm.rename(event.item, event.name)
                is PaneEvent.Compress -> vm.compress(event.sources, event.name, event.format, event.level, event.password, event.encryption)
                is PaneEvent.ExtractTo -> vm.extractTo(event.archives, event.destination)
                is PaneEvent.Transfer -> vm.transfer(event.paths, event.destination, event.move)
                is PaneEvent.TransferToAppStorage -> vm.transferToAppStorage(event.paths, event.treeUri, event.documentId, event.move)
                is PaneEvent.TransferToNetwork -> vm.transferToNetwork(event.paths, event.serverId, event.path, event.move)
                PaneEvent.Hash -> vm.properties.hash()
            }
        }
    }
    val checks = remember(vm) { NameChecks(vm::newNameProblem, vm::renameProblem, vm::compressNameProblem) }

    BrowserPaneContent(
        state = state,
        properties = properties,
        listState = listState,
        gridState = gridState,
        snackbar = snackbar,
        active = active,
        dualPane = other != null,
        sidePanelAllowed = sidePanelAllowed,
        shortHeight = shortHeight,
        expanded = expanded,
        insets = insets,
        checks = checks,
        onEvent = onEvent,
        modifier = modifier,
    )

    editorTarget.value?.let { (editorPath, htmlMode) ->
        FileEditorDialog(
            path = editorPath,
            initialHtmlPreview = htmlMode,
            onOpenWith = { p -> vm.openWith(p) },
            onShare = { p -> vm.share(listOf(p)) },
            onSaved = { vm.refresh(silent = true) },
            onDismiss = { editorTarget.value = null },
        )
    }

    mediaTarget.value?.let { (mediaItems, startIndex) ->
        MediaViewerDialog(
            items = mediaItems,
            initialIndex = startIndex,
            canDelete = state.writable,
            onOpenWith = { p -> vm.openWith(p) },
            onShare = { p -> vm.share(listOf(p)) },
            onDelete = { p -> vm.requestDelete(listOf(p)) },
            onDismiss = { mediaTarget.value = null },
        )
    }
}

private fun act(vm: BrowserViewModel, action: ItemAction, paths: List<String>, other: OtherPane?, compressFallback: String) {
    val single = paths.singleOrNull()
    when (action) {
        ItemAction.OPEN_ARCHIVE, ItemAction.OPEN_AS_ARCHIVE -> single?.let(vm::openArchive)
        ItemAction.EXTRACT_HERE -> vm.extractHere(paths)
        ItemAction.EXTRACT_TO_FOLDER -> vm.extractToFolder(paths)
        ItemAction.EXTRACT_TO -> vm.requestExtractTo(paths, start = other?.path)
        ItemAction.VIEW_HTML -> single?.let { vm.openEditor(it, htmlPreview = true) }
        ItemAction.EDIT_TEXT -> single?.let { vm.openEditor(it, htmlPreview = false) }
        ItemAction.OPEN_WITH -> single?.let(vm::openWith)
        ItemAction.COPY -> vm.copyToClipboard(paths)
        ItemAction.CUT -> vm.cutToClipboard(paths)
        ItemAction.DELETE -> vm.requestDelete(paths)
        ItemAction.SHARE -> vm.share(paths)
        ItemAction.RENAME -> single?.let(vm::requestRename)
        ItemAction.COPY_TO -> vm.requestTransfer(paths, move = false, start = other?.path)
        ItemAction.MOVE_TO -> vm.requestTransfer(paths, move = true, start = other?.path)
        ItemAction.COPY_TO_OTHER_PANE -> other?.let { vm.transfer(paths, it.path, move = false, writable = it.writable) }
        ItemAction.MOVE_TO_OTHER_PANE -> other?.let { vm.transfer(paths, it.path, move = true, writable = it.writable) }
        ItemAction.OPEN_IN_OTHER_PANE -> if (single != null && other != null) {
            vm.clearSelection()
            other.open(single)
        }
        ItemAction.COMPRESS -> vm.requestCompress(paths, compressFallback)
        ItemAction.BOOKMARK -> single?.let(vm::bookmark)
        ItemAction.PROPERTIES -> vm.showProperties(paths)
    }
}

// Keyboard shortcuts for tablets and desktop mode; true when the key was used.
private fun handleKey(e: KeyEvent, state: BrowserUiState, onEvent: (PaneEvent) -> Unit): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val selected = state.selection.toList()
    val one = state.selectedItems.singleOrNull()
    return when {
        e.isCtrlPressed && e.key == Key.A -> onEvent(PaneEvent.SelectAll).let { true }
        e.isCtrlPressed && e.key == Key.C && selected.isNotEmpty() -> onEvent(PaneEvent.Act(ItemAction.COPY, selected)).let { true }
        e.isCtrlPressed && e.key == Key.X && selected.isNotEmpty() -> onEvent(PaneEvent.Act(ItemAction.CUT, selected)).let { true }
        e.isCtrlPressed && e.key == Key.V && state.clip != null -> onEvent(PaneEvent.Paste).let { true }
        e.key == Key.Delete && selected.isNotEmpty() -> onEvent(PaneEvent.Act(ItemAction.DELETE, selected)).let { true }
        e.key == Key.F2 && one != null -> onEvent(PaneEvent.Act(ItemAction.RENAME, listOf(one.path))).let { true }
        (e.key == Key.Backspace || (e.isAltPressed && e.key == Key.DirectionLeft)) && state.canGoUp -> onEvent(PaneEvent.GoUp).let { true }
        // Only with one item picked; otherwise Enter stays with the focused row, which opens it.
        (e.key == Key.Enter || e.key == Key.NumPadEnter) && one != null -> {
            onEvent(PaneEvent.ClearSelection)
            onEvent(PaneEvent.Open(one))
            true
        }
        e.key == Key.Escape && state.selecting -> onEvent(PaneEvent.ClearSelection).let { true }
        else -> false
    }
}

@Composable
internal fun BrowserPaneContent(
    state: BrowserUiState,
    properties: PropertiesState?,
    listState: LazyListState,
    gridState: LazyGridState,
    snackbar: SnackbarHostState,
    active: Boolean,
    dualPane: Boolean,
    sidePanelAllowed: Boolean,
    shortHeight: Boolean,
    expanded: Boolean,
    insets: WindowInsets,
    checks: NameChecks,
    onEvent: (PaneEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(state.reveal, state.items) {
        val target = state.reveal ?: return@LaunchedEffect
        val index = state.items.indexOfFirst { it.path == target }
        if (index < 0) return@LaunchedEffect
        val at = index + headerCount(state)
        if (state.settings.viewMode == ViewMode.GRID) gridState.animateScrollToItem(at) else listState.animateScrollToItem(at)
        onEvent(PaneEvent.Revealed)
    }

    // Keyboard shortcuts need focus inside the pane, which touch alone never gives it.
    val focus = remember { FocusRequester() }
    LaunchedEffect(active) { if (active) runCatching { focus.requestFocus() } }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val panel = sidePanelAllowed && maxWidth >= 840.dp && state.dialog is BrowserDialog.Properties && properties != null
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { handleKey(it, state, onEvent) }
                .onFocusChanged { if (it.hasFocus) onEvent(PaneEvent.Focus) }
                .pointerInput(Unit) {
                    // Any touch in a pane makes it the one the app's actions and back apply to, without taking the touch away from the row under it.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        onEvent(PaneEvent.Focus)
                        runCatching { focus.requestFocus() }
                    }
                }
                .focusRequester(focus)
                .focusable(),
            contentWindowInsets = insets,
            topBar = {
                PaneTopBar(
                    state = state,
                    wide = wide,
                    shortHeight = shortHeight,
                    expanded = expanded && wide,
                    dualPane = dualPane,
                    highlighted = dualPane && active,
                    insets = insets,
                    onEvent = onEvent,
                )
            },
            bottomBar = { PaneBottom(state, wide, dualPane, insets, onEvent) },
            floatingActionButton = { PaneFab(state, onEvent) },
            snackbarHost = { if (active) SnackbarHost(snackbar) },
        ) { padding ->
            Row(Modifier.padding(padding).fillMaxSize()) {
                PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = { onEvent(PaneEvent.Refresh) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    when (val content = state.content) {
                        FolderContent.Loading -> LoadingPane(text = stringResource(R.string.browser_loading))
                        is FolderContent.Failed -> FailedFolder(content, state.canGoUp, onEvent)
                        FolderContent.Ready -> if (state.items.isEmpty()) {
                            EmptyFolder(state)
                        } else {
                            FolderListing(state, listState, gridState, dualPane, onEvent)
                        }
                    }
                }
                if (panel) {
                    VerticalDivider()
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.width(360.dp).fillMaxHeight()) {
                        PropertiesContent(
                            properties,
                            onHash = { onEvent(PaneEvent.Hash) },
                            onClose = { onEvent(PaneEvent.DismissDialog) },
                            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                        )
                    }
                }
            }
        }
        PaneDialogs(state, properties, propertiesInPanel = panel, checks = checks, onEvent = onEvent)
    }
}
