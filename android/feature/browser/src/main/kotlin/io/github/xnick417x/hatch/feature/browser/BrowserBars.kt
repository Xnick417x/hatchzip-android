package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.FileOperationService
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.SortField
import io.github.xnick417x.hatch.ui.components.Breadcrumbs
import io.github.xnick417x.hatch.ui.components.crumbs

// The folder's title: the volume's label at its root, the device for "/", the name elsewhere.
@Composable
internal fun folderTitle(state: BrowserUiState): String = when {
    state.isVolumeRoot -> state.volume?.label.orEmpty()
    state.path == "/" -> stringResource(R.string.browser_device_root)
    else -> nameOf(state.path)
}

@Composable
internal fun PaneTopBar(
    state: BrowserUiState,
    wide: Boolean,
    shortHeight: Boolean,
    expanded: Boolean,
    dualPane: Boolean,
    highlighted: Boolean,
    insets: WindowInsets,
    onEvent: (PaneEvent) -> Unit,
) {
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
    )
    val barInsets = insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val segments = crumbs(state.path, state.volume?.path, state.volume?.label ?: if (state.volume == null) stringResource(R.string.browser_device_root) else null)
    Column {
        if (state.selecting) {
            SelectionTopBar(state, wide, dualPane, colors, barInsets, onEvent)
        } else {
            TopAppBar(
                colors = colors,
                windowInsets = barInsets,
                title = {
                    // A phone on its side has little height, so the path takes the title's place instead of a row of its own.
                    if (shortHeight) {
                        Breadcrumbs(segments = segments, onClick = { onEvent(PaneEvent.Navigate(it)) })
                    } else {
                        Text(folderTitle(state), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = {
                    if (state.canGoUp) {
                        IconButton(onClick = { onEvent(PaneEvent.GoUp) }) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = stringResource(R.string.browser_up))
                        }
                    }
                },
                actions = { FolderActions(state, expanded, onEvent) },
            )
        }
        if (!shortHeight) {
            Surface(color = colors.containerColor) {
                Breadcrumbs(segments = segments, onClick = { onEvent(PaneEvent.Navigate(it)) })
            }
        }
        if (highlighted) {
            HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
        } else {
            HorizontalDivider()
        }
    }
}

@Composable
private fun FolderActions(state: BrowserUiState, expanded: Boolean, onEvent: (PaneEvent) -> Unit) {
    IconButton(onClick = { onEvent(PaneEvent.Search) }) {
        Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.browser_search))
    }
    if (expanded) {
        IconButton(onClick = { onEvent(PaneEvent.New(folder = true)) }, enabled = state.writable) {
            Icon(Icons.Outlined.CreateNewFolder, contentDescription = stringResource(R.string.browser_new_folder))
        }
    }
    val grid = state.settings.viewMode == ViewMode.GRID
    IconButton(onClick = { onEvent(PaneEvent.SetViewMode(if (grid) ViewMode.LIST else ViewMode.GRID)) }) {
        if (grid) {
            Icon(Icons.AutoMirrored.Outlined.ViewList, contentDescription = stringResource(R.string.browser_view_list))
        } else {
            Icon(Icons.Outlined.GridView, contentDescription = stringResource(R.string.browser_view_grid))
        }
    }
    SortMenu(state, onEvent)
    var more by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { more = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
        }
        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
            fun pick(event: PaneEvent) {
                more = false
                onEvent(event)
            }
            CheckboxItem(
                text = stringResource(R.string.browser_show_hidden),
                checked = state.settings.showHidden,
                leadingIcon = { Icon(Icons.Outlined.Visibility, contentDescription = null) },
                onClick = { pick(PaneEvent.SetShowHidden(!state.settings.showHidden)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_select_all)) },
                leadingIcon = { Icon(Icons.Outlined.SelectAll, contentDescription = null) },
                enabled = state.items.isNotEmpty(),
                onClick = { pick(PaneEvent.SelectAll) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_folder)) },
                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                enabled = state.writable,
                onClick = { pick(PaneEvent.New(folder = true)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_file)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                enabled = state.writable,
                onClick = { pick(PaneEvent.New(folder = false)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_bookmark_folder)) },
                leadingIcon = { Icon(Icons.Outlined.BookmarkAdd, contentDescription = null) },
                onClick = { pick(PaneEvent.BookmarkFolder) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_folder_properties)) },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = { pick(PaneEvent.FolderProperties) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_settings)) },
                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                onClick = { pick(PaneEvent.Settings) },
            )
        }
    }
}

@Composable
private fun SortMenu(state: BrowserUiState, onEvent: (PaneEvent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val sort = state.settings.sort
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.browser_sort))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val fields = listOf(
                SortField.NAME to R.string.browser_sort_name,
                SortField.SIZE to R.string.browser_sort_size,
                SortField.DATE to R.string.browser_sort_date,
                SortField.TYPE to R.string.browser_sort_type,
            )
            fields.forEach { (field, label) ->
                CheckedItem(stringResource(label), sort.field == field) { onEvent(PaneEvent.SetSort(sort.copy(field = field))) }
            }
            HorizontalDivider()
            CheckedItem(stringResource(R.string.browser_sort_ascending), !sort.descending) { onEvent(PaneEvent.SetSort(sort.copy(descending = false))) }
            CheckedItem(stringResource(R.string.browser_sort_descending), sort.descending) { onEvent(PaneEvent.SetSort(sort.copy(descending = true))) }
            HorizontalDivider()
            CheckboxItem(
                text = stringResource(R.string.browser_sort_folders_first),
                checked = sort.foldersFirst,
                onClick = { onEvent(PaneEvent.SetSort(sort.copy(foldersFirst = !sort.foldersFirst))) },
            )
        }
    }
}

// One option of a group where exactly one is on; TalkBack reads it as a radio button, selected or not.
@Composable
private fun CheckedItem(text: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        modifier = Modifier.semantics {
            selected = checked
            role = Role.RadioButton
        },
        text = { Text(text) },
        leadingIcon = {
            // An empty slot of the same size keeps the labels lined up.
            if (checked) Icon(Icons.Filled.Check, contentDescription = null) else Spacer(Modifier.padding(12.dp))
        },
        onClick = onClick,
    )
}

// An on or off option. The whole row carries the checkbox state for TalkBack; the checkbox itself is only drawn, so it isn't a second focus stop.
@Composable
private fun CheckboxItem(
    text: String,
    checked: Boolean,
    onClick: () -> Unit,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    DropdownMenuItem(
        modifier = Modifier.semantics {
            toggleableState = ToggleableState(checked)
            role = Role.Checkbox
        },
        text = { Text(text) },
        leadingIcon = leadingIcon,
        trailingIcon = { Checkbox(checked = checked, onCheckedChange = null) },
        onClick = onClick,
    )
}

@Composable
private fun SelectionTopBar(
    state: BrowserUiState,
    wide: Boolean,
    dualPane: Boolean,
    colors: androidx.compose.material3.TopAppBarColors,
    insets: WindowInsets,
    onEvent: (PaneEvent) -> Unit,
) {
    val count = state.selection.size
    TopAppBar(
        colors = colors,
        windowInsets = insets,
        title = { Text(pluralStringResource(R.plurals.browser_selected_count, count, count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = { onEvent(PaneEvent.ClearSelection) }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_close_selection))
            }
        },
        actions = {
            IconButton(onClick = { onEvent(PaneEvent.SelectAll) }) {
                Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
            }
            IconButton(onClick = { onEvent(PaneEvent.InvertSelection) }) {
                Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_invert_selection))
            }
            if (wide) SelectionActions(state, dualPane, onEvent)
        },
    )
}

// The selection's buttons and overflow, in the top bar on wide panes and the bottom bar otherwise.
@Composable
private fun SelectionActions(state: BrowserUiState, dualPane: Boolean, onEvent: (PaneEvent) -> Unit) {
    val selected = state.selectedItems
    val actions = remember(selected, state.busy, state.writable, state.engineAvailable, dualPane) {
        availableActions(selected, state.busy, state.writable, state.engineAvailable, dualPane)
    }
    val paths = remember(selected) { selected.map { it.path } }
    primaryActions.forEach { action ->
        val a = actions.firstOrNull { it.action == action } ?: return@forEach
        IconButton(onClick = { onEvent(PaneEvent.Act(action, paths)) }, enabled = a.enabled) {
            Icon(actionIcon(action), contentDescription = stringResource(actionLabel(action)))
        }
    }
    var more by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { more = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_more))
        }
        ActionMenu(
            expanded = more,
            actions = actions.filterNot { it.action in primaryActions },
            onDismiss = { more = false },
            onAction = {
                more = false
                onEvent(PaneEvent.Act(it, paths))
            },
        )
    }
}

@Composable
internal fun SelectionBottomBar(state: BrowserUiState, dualPane: Boolean, insets: WindowInsets, onEvent: (PaneEvent) -> Unit) {
    BottomAppBar(windowInsets = insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            SelectionActions(state, dualPane, onEvent)
        }
    }
}

// A slim bar with the running operation's progress and a way to stop it.
@Composable
internal fun OperationStrip(op: OperationState, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val title = remember(op.operation) { FileOperationService.title(context, op) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        Column {
            val f = op.fraction
            if (f == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp))
            } else {
                LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(4.dp))
            }
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(title, op.currentName).joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCancel) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_cancel_operation))
                }
            }
        }
    }
}

// The bottom area: the operation strip, then the selection bar on narrow panes.
@Composable
internal fun PaneBottom(state: BrowserUiState, wide: Boolean, dualPane: Boolean, insets: WindowInsets, onEvent: (PaneEvent) -> Unit) {
    val bar = state.selecting && !wide
    Column {
        state.activeOperation?.let { op ->
            OperationStrip(
                op,
                onCancel = { onEvent(PaneEvent.CancelOperation(op.id)) },
                // Without a bar below it the strip itself sits on the system bar's edge.
                modifier = if (bar) Modifier else Modifier.windowInsetsPadding(insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
            )
        }
        if (bar) SelectionBottomBar(state, dualPane, insets, onEvent)
    }
}

@Composable
internal fun PaneFab(state: BrowserUiState, onEvent: (PaneEvent) -> Unit) {
    if (state.selecting || state.content !is FolderContent.Ready) return
    val clip = state.clip
    if (clip != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallFloatingActionButton(onClick = { onEvent(PaneEvent.ClearClipboard) }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_clear_clipboard))
            }
            val n = clip.count
            val label = if (clip.mode == ClipMode.CUT) {
                pluralStringResource(R.plurals.browser_paste_move, n, n)
            } else {
                pluralStringResource(R.plurals.browser_paste_copy, n, n)
            }
            ExtendedFloatingActionButton(
                onClick = { onEvent(PaneEvent.Paste) },
                icon = { Icon(Icons.Outlined.ContentPaste, contentDescription = null) },
                text = { Text(label) },
                // The button's animated text is not read out by accessibility services on its own, as checked with a UI Automator dump on Android 16, so it carries a label.
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
        return
    }
    if (!state.writable) return
    var open by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton(onClick = { open = true }) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.browser_new))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_folder)) },
                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                onClick = {
                    open = false
                    onEvent(PaneEvent.New(folder = true))
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_new_file)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                onClick = {
                    open = false
                    onEvent(PaneEvent.New(folder = false))
                },
            )
        }
    }
}
