package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.VolumeKind
import io.github.xnick417x.hatch.ui.components.FileGridCell
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FileRow
import io.github.xnick417x.hatch.ui.components.SectionHeader
import io.github.xnick417x.hatch.ui.components.StorageDestination

sealed interface BrowserOpenTarget {
    data class Local(val path: String) : BrowserOpenTarget
    data class AppStorage(val treeUri: String, val label: String) : BrowserOpenTarget
    data class Network(val serverId: String) : BrowserOpenTarget
}

// Per-pane independent view mode and sizing used in Dual Pane Mode (Two column, Extra large list, and Large grid are disabled in dual pane).
internal data class PaneViewConfig(
    val viewMode: ViewMode,
    val listSize: Int,
    val gridSize: Int,
) {
    fun withoutDualList(): PaneViewConfig = copy(
        viewMode = if (viewMode == ViewMode.DUAL_LIST) ViewMode.LIST else viewMode,
        listSize = listSize.coerceIn(0, 2),
        gridSize = gridSize.coerceIn(0, 2),
    )
}

internal data class PaneDestination(
    val destination: StorageDestination,
    val label: String,
    val writable: Boolean,
    val openLocal: ((String) -> Unit)? = null,
    val refresh: () -> Unit = {},
)

@Composable
internal fun DualPaneMoveConfirmDialog(
    count: Int,
    destinationLabel: String,
    onConfirm: (dontAskAgain: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var dontAskAgain by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.browser_dual_move_title, count, count)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.browser_dual_move_body, destinationLabel))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { dontAskAgain = !dontAskAgain }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = dontAskAgain, onCheckedChange = { dontAskAgain = it })
                    Text(
                        stringResource(R.string.browser_dont_ask_again),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(dontAskAgain) }) {
                Text(stringResource(R.string.browser_move))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_cancel))
            }
        },
    )
}

@Composable
internal fun PaneLocationPickerDialog(
    onSelect: (BrowserOpenTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val data = remember(context) { DataGraph.get(context) }
    val files = remember(context) { FilesGraph.get(context) }
    val volumes by files.volumes.volumes.collectAsState()
    val bookmarks by data.places.bookmarks.collectAsState(initial = emptyList())
    val servers by data.networkServers.servers.collectAsState(initial = emptyList())
    var appStorages by remember { mutableStateOf<List<AppStorageProvider>>(emptyList()) }

    LaunchedEffect(Unit) {
        files.volumes.refresh()
        appStorages = runCatching { files.appStorage.grantedTrees() }.getOrDefault(emptyList())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_switch_storage)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SectionHeader(stringResource(R.string.browser_storage_device))
                volumes.forEach { vol ->
                    val icon = when (vol.kind) {
                        VolumeKind.INTERNAL, VolumeKind.SYSTEM -> Icons.Outlined.Storage
                        VolumeKind.SD_CARD -> Icons.Outlined.SdStorage
                        VolumeKind.USB -> Icons.Outlined.Usb
                    }
                    ListItem(
                        headlineContent = { Text(vol.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(vol.path, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { Icon(icon, contentDescription = null) },
                        modifier = Modifier.clickable { onSelect(BrowserOpenTarget.Local(vol.path)) },
                    )
                }

                if (bookmarks.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    SectionHeader(stringResource(R.string.browser_storage_bookmarks))
                    bookmarks.forEach { bm ->
                        val serverId = bm.serverId
                        val treeUri = bm.treeUri
                        val where = when {
                            serverId != null -> (servers.firstOrNull { it.id == serverId }?.displayName ?: "") + (bm.remotePath ?: "/")
                            treeUri != null -> listOfNotNull(bm.appLabel).plus(bm.safTrail.orEmpty().drop(1).map { it.name }).joinToString("/")
                            else -> bm.path
                        }
                        ListItem(
                            headlineContent = { Text(bm.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(where, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { Icon(Icons.Outlined.Bookmark, contentDescription = null) },
                            modifier = Modifier.clickable {
                                when {
                                    serverId != null -> {
                                        if (bm.isFile) BrowseStart.remoteFile(serverId, bm.remotePath ?: "/") else BrowseStart.remote(serverId, bm.remotePath ?: "/")
                                        onSelect(BrowserOpenTarget.Network(serverId))
                                    }
                                    treeUri != null -> {
                                        val trail = bm.safTrail.orEmpty().map { it.documentId to it.name }
                                        if (bm.isFile) BrowseStart.appStorageFile(treeUri, trail) else BrowseStart.appStorage(treeUri, trail)
                                        onSelect(BrowserOpenTarget.AppStorage(treeUri, bm.appLabel.orEmpty()))
                                    }
                                    bm.isFile -> {
                                        BrowseStart.localFile(bm.path)
                                        onSelect(BrowserOpenTarget.Local(bm.path.substringBeforeLast('/')))
                                    }
                                    else -> onSelect(BrowserOpenTarget.Local(bm.path))
                                }
                            },
                        )
                    }
                }

                if (appStorages.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    SectionHeader(stringResource(R.string.browser_storage_apps))
                    appStorages.forEach { app ->
                        val uri = app.treeUri ?: return@forEach
                        ListItem(
                            headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(app.authority, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { Icon(Icons.Outlined.FolderSpecial, contentDescription = null) },
                            modifier = Modifier.clickable { onSelect(BrowserOpenTarget.AppStorage(uri, app.label)) },
                        )
                    }
                }

                if (servers.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    SectionHeader(stringResource(R.string.browser_storage_network))
                    servers.forEach { srv ->
                        ListItem(
                            headlineContent = { Text(srv.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${srv.protocol.label} • ${srv.host}:${srv.port}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { Icon(Icons.Outlined.Dns, contentDescription = null) },
                            modifier = Modifier.clickable { onSelect(BrowserOpenTarget.Network(srv.id)) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_cancel))
            }
        },
    )
}

@Composable
internal fun ParentFolderRow(
    minHeight: Dp,
    verticalPadding: Dp,
    iconSize: Dp,
    horizontalPadding: Dp = 12.dp,
    iconGap: Dp = 14.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FileRow(
        title = "..",
        subtitle = stringResource(R.string.browser_parent_folder),
        selected = false,
        minHeight = minHeight,
        verticalPadding = verticalPadding,
        horizontalPadding = horizontalPadding,
        iconGap = iconGap,
        titleStyle = MaterialTheme.typography.bodyLarge,
        onClick = onClick,
        onLongClick = {},
        modifier = modifier,
        leading = { FileIcon(FileKind.FOLDER, size = iconSize) },
    )
}

@Composable
internal fun ParentFolderGridCell(
    cellSize: Dp,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FileGridCell(
        title = "..",
        subtitle = if (compact) "" else stringResource(R.string.browser_parent_folder),
        selected = false,
        compact = compact,
        onClick = onClick,
        onLongClick = {},
        modifier = modifier,
        thumbnail = { FileIcon(FileKind.FOLDER, size = cellSize * 0.58f) },
    )
}

@Composable
internal fun CompactPaneHeader(
    title: String,
    subtitle: String?,
    highlighted: Boolean,
    insets: WindowInsets,
    onSwitchLocation: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    breadcrumbs: (@Composable () -> Unit)? = null,
) {
    val container = if (highlighted) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface
    val barInsets = insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Surface(color = container, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.windowInsetsPadding(barInsets)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(start = 8.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onSwitchLocation)
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(
                        Icons.Outlined.ArrowDropDown,
                        contentDescription = stringResource(R.string.browser_switch_storage),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                actions()
            }
            breadcrumbs?.invoke()
            if (highlighted) {
                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
            } else {
                HorizontalDivider()
            }
        }
    }
}
