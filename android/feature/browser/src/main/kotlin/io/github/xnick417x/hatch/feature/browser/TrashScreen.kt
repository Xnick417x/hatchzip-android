package io.github.xnick417x.hatch.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.LoadingPane
import io.github.xnick417x.hatch.ui.components.rememberFormats
import kotlinx.coroutines.launch

// What was deleted to the trash on every volume, to restore or delete for good.
@Composable
fun TrashScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val vm: TrashViewModel = viewModel(key = "trash") {
        val files = FilesGraph.get(context)
        TrashViewModel(TrashRepositoryAccess(files.trash), files.operations)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val res = LocalContext.current.resources
    LaunchedEffect(vm) {
        vm.messages.collect { m ->
            launch {
                val text = messageText(res, m)
                val r = snackbar.showSnackbar(
                    text.text,
                    text.action,
                    withDismissAction = text.action != null,
                    duration = if (text.action != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                if (r == SnackbarResult.ActionPerformed) vm.onMessageAction(m)
            }
        }
    }
    // The ViewModel reads the trash when it starts; this catches what changed while away.
    val resumed = remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (resumed.value) vm.refresh()
        resumed.value = true
    }
    BackHandler(enabled = state.selecting) { vm.clearSelection() }
    TrashContent(
        state = state,
        snackbar = snackbar,
        onBack = onBack,
        onToggle = vm::toggle,
        onSelectAll = vm::selectAll,
        onClearSelection = vm::clearSelection,
        onRestore = vm::restoreSelected,
        onDelete = vm::requestDeleteSelected,
        onEmpty = vm::requestEmpty,
        onRetry = vm::refresh,
        onConfirm = vm::confirm,
        onDismissDialog = vm::dismissDialog,
        modifier = modifier,
    )
}

@Composable
internal fun TrashContent(
    state: TrashUiState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onEmpty: () -> Unit,
    onRetry: () -> Unit,
    onConfirm: () -> Unit,
    onDismissDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                Column {
                    TopAppBar(
                        navigationIcon = {
                            if (state.selecting) {
                                IconButton(onClick = onClearSelection) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
                                }
                            } else {
                                IconButton(onClick = onBack) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                                }
                            }
                        },
                        title = {
                            val n = state.selection.size
                            Text(
                                if (state.selecting) pluralStringResource(R.plurals.browser_selected_count, n, n) else stringResource(R.string.browser_trash),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            if (state.selecting) {
                                IconButton(onClick = onSelectAll) {
                                    Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                                }
                                if (wide) {
                                    IconButton(onClick = onRestore, enabled = !state.working) {
                                        Icon(Icons.Outlined.RestoreFromTrash, contentDescription = stringResource(R.string.browser_restore))
                                    }
                                    IconButton(onClick = onDelete, enabled = !state.working) {
                                        Icon(Icons.Outlined.DeleteForever, contentDescription = stringResource(R.string.browser_delete_forever))
                                    }
                                }
                            } else {
                                IconButton(onClick = onEmpty, enabled = state.items.isNotEmpty() && !state.working) {
                                    Icon(Icons.Outlined.DeleteSweep, contentDescription = stringResource(R.string.browser_trash_empty_action))
                                }
                            }
                        },
                    )
                    if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else HorizontalDivider()
                }
            },
            bottomBar = {
                if (state.selecting && !wide) {
                    BottomAppBar {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton(onClick = onRestore, enabled = !state.working) {
                                Icon(Icons.Outlined.RestoreFromTrash, contentDescription = null)
                                Text(stringResource(R.string.browser_restore), modifier = Modifier.padding(start = 8.dp))
                            }
                            TextButton(onClick = onDelete, enabled = !state.working) {
                                Icon(Icons.Outlined.DeleteForever, contentDescription = null)
                                Text(stringResource(R.string.browser_delete_forever), modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when {
                    state.loading -> LoadingPane(text = stringResource(R.string.browser_trash_loading))
                    state.error != null -> ScrollableCentered {
                        Column(
                            Modifier.widthIn(max = 480.dp).padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(state.error.ifEmpty { stringResource(R.string.browser_msg_error) }, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = onRetry) { Text(stringResource(R.string.browser_retry)) }
                        }
                    }
                    state.items.isEmpty() -> ScrollableCentered {
                        Box(Modifier.height(320.dp)) {
                            EmptyState(
                                icon = Icons.Outlined.DeleteOutline,
                                title = stringResource(R.string.browser_trash_empty_title),
                                body = stringResource(R.string.browser_trash_empty_body),
                            )
                        }
                    }
                    else -> TrashList(state, onToggle)
                }
            }
        }
        TrashDialogs(state.dialog, onConfirm, onDismissDialog)
    }
}

@Composable
private fun TrashList(state: TrashUiState, onToggle: (String) -> Unit) {
    val formats = rememberFormats()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(state.items, key = { it.id }) { item ->
            val selected = item.id in state.selection
            val kind = remember(item.name, item.isDirectory) { FileKind.of(item.name, item.isDirectory) }
            ListItem(
                headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                supportingContent = {
                    Column {
                        Text(
                            stringResource(R.string.browser_trash_from, parentOf(item.originalPath).orEmpty()),
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                        Text(stringResource(R.string.browser_trash_deleted, formats.relative(item.deletedAt), formats.shortSize(item.size)), maxLines = 1)
                    }
                },
                leadingContent = { FileIcon(kind, selected = selected) },
                colors = ListItemDefaults.colors(
                    containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                ),
                // Trashed files can't be opened, so a tap selects, the same as a long press.
                modifier = Modifier
                    .widthIn(max = ReadingWidth)
                    .semantics { this.selected = selected }
                    .combinedClickable(onClick = { onToggle(item.id) }, onLongClick = { onToggle(item.id) }),
            )
        }
    }
}

@Composable
private fun TrashDialogs(dialog: TrashDialog?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val formats = rememberFormats()
    when (dialog) {
        null -> Unit
        is TrashDialog.DeleteForever -> ConfirmDialog(
            title = pluralStringResource(R.plurals.browser_delete_forever_title, dialog.items.size, dialog.items.size),
            text = stringResource(R.string.browser_delete_forever_body, formats.size(dialog.bytes)),
            confirm = stringResource(R.string.browser_delete_forever),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            dismiss = stringResource(R.string.browser_cancel),
            destructive = true,
            icon = Icons.Outlined.DeleteForever,
        )
        is TrashDialog.EmptyAll -> ConfirmDialog(
            title = stringResource(R.string.browser_empty_trash_title),
            text = pluralStringResource(R.plurals.browser_empty_trash_body, dialog.items.size, dialog.items.size, formats.size(dialog.bytes)),
            confirm = stringResource(R.string.browser_trash_empty_action),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            dismiss = stringResource(R.string.browser_cancel),
            destructive = true,
            icon = Icons.Outlined.DeleteSweep,
        )
        is TrashDialog.ErrorDetails -> AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Outlined.ErrorOutline, contentDescription = null) },
            title = { Text(stringResource(R.string.browser_details_title)) },
            text = {
                SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        dialog.errors.forEach { Text(it) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_close)) } },
        )
    }
}
