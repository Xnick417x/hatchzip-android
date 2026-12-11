package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FileThumbnail
import io.github.xnick417x.hatch.ui.components.rememberFormats
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import kotlinx.coroutines.launch

// Finds files and folders by name below root.
@Composable
fun SearchScreen(
    root: String,
    onOpenFolder: (String) -> Unit,
    onOpenArchive: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val goToLocation: (FileItem) -> Unit = { item ->
        BrowseStart.revealLocal(item.path)
        onOpenFolder(parentOf(item.path) ?: item.path)
    }
    val context = LocalContext.current.applicationContext
    val vm: SearchViewModel = viewModel(key = "search-$root") {
        val files = FilesGraph.get(context)
        val data = DataGraph.get(context)
        SearchViewModel(
            handle = createSavedStateHandle(),
            root = root,
            files = files.files,
            settings = data.settings,
            places = data.places,
            launcher = OpenerLauncher(files.opener),
            engineAvailable = EngineGraph.get(context).loadError == null,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val res = LocalContext.current.resources
    val openFolder by rememberUpdatedState(onOpenFolder)
    val openArchive by rememberUpdatedState(onOpenArchive)
    LaunchedEffect(vm) {
        vm.effects.collect { e ->
            when (e) {
                is SearchEffect.OpenFolder -> openFolder(e.path)
                is SearchEffect.OpenArchive -> openArchive(e.path)
                is SearchEffect.Show -> launch {
                    val text = messageText(res, e.message)
                    val r = snackbar.showFastSnackbar(text.text, text.action, withDismissAction = text.action != null)
                    if (r == SnackbarResult.ActionPerformed) vm.onMessageAction(e.message)
                }
            }
        }
    }
    SearchContent(
        state = state,
        snackbar = snackbar,
        onQuery = vm::setQuery,
        onOpen = vm::open,
        onGoToLocation = { goToLocation(it) },
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
internal fun SearchContent(
    state: SearchUiState,
    snackbar: SnackbarHostState,
    onQuery: (String) -> Unit,
    onOpen: (FileItem) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onGoToLocation: (FileItem) -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val rootName = if (state.root == "/") stringResource(R.string.browser_device_root) else nameOf(state.root)
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                        }
                    },
                    title = {
                        SearchBarDefaults.InputField(
                            query = state.query,
                            onQueryChange = onQuery,
                            onSearch = { keyboard?.hide() },
                            expanded = false,
                            onExpandedChange = {},
                            placeholder = { Text(stringResource(R.string.browser_search_hint, rootName), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    },
                    actions = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { onQuery("") }) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_search_clear))
                            }
                        }
                    },
                )
                if (state.searching) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                } else {
                    HorizontalDivider()
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                state.query.isBlank() -> ScrollableCentered {
                    Box(Modifier.height(320.dp)) {
                        EmptyState(
                            icon = Icons.Outlined.Search,
                            title = stringResource(R.string.browser_search_start_title),
                            body = stringResource(R.string.browser_search_start_body),
                        )
                    }
                }
                state.done && state.results.isEmpty() -> ScrollableCentered {
                    Box(Modifier.height(320.dp)) {
                        EmptyState(
                            icon = Icons.Outlined.SearchOff,
                            title = stringResource(R.string.browser_search_none_title),
                            body = stringResource(R.string.browser_search_none_body, state.query.trim()),
                        )
                    }
                }
                else -> SearchResults(state, onOpen, onGoToLocation)
            }
        }
    }
}

@Composable
private fun SearchResults(state: SearchUiState, onOpen: (FileItem) -> Unit, onGoToLocation: (FileItem) -> Unit) {
    val formats = rememberFormats()
    val rootName = if (state.root == "/") stringResource(R.string.browser_device_root) else nameOf(state.root)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "status", contentType = "status") {
            val n = state.results.size
            Row(Modifier.widthIn(max = ReadingWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    when {
                        state.searching && n == 0 -> stringResource(R.string.browser_searching)
                        state.limitReached -> stringResource(R.string.browser_search_limit, state.limit)
                        else -> pluralStringResource(R.plurals.browser_search_results, n, n)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(state.results, key = { it.path }, contentType = { "result" }) { item ->
            val where = remember(item.path, state.root) {
                val parent = parentOf(item.path).orEmpty()
                parent.removePrefix(state.root).trim('/')
            }
            ListItem(
                headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                supportingContent = {
                    Column {
                        Text(where.ifEmpty { rootName }, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (item.isDirectory) {
                            Text(formats.date(item.lastModified), maxLines = 1)
                        } else {
                            Text(stringResource(R.string.browser_file_subtitle, formats.shortSize(item.size), formats.date(item.lastModified)), maxLines = 1)
                        }
                    }
                },
                leadingContent = { FileThumbnail(item.path, item.kind) },
                trailingContent = {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_item_options, item.name))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_go_to_location)) },
                                leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    onGoToLocation(item)
                                },
                            )
                        }
                    }
                },
                modifier = Modifier.widthIn(max = ReadingWidth).clickable { onOpen(item) },
            )
        }
    }
}
