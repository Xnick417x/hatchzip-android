package io.github.xnick417x.hatch.feature.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.ClipSource
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.FolderStats
import io.github.xnick417x.hatch.files.SafItem
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FileRow
import io.github.xnick417x.hatch.ui.components.FolderPickerDialog
import io.github.xnick417x.hatch.ui.components.LoadingPane
import io.github.xnick417x.hatch.ui.components.NameDialog
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.rememberFormats
import kotlinx.coroutines.launch

// Folder browser for a granted SAF app storage tree (Termux, emulators, etc.).
@Composable
fun AppStorageScreen(
    treeUri: String,
    label: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val filesGraph = remember(context) { FilesGraph.get(context) }
    val repo = filesGraph.appStorage
    val clipboard = filesGraph.clipboard
    val clip by clipboard.content.collectAsState()
    val rootId = remember(treeUri) { runCatching { repo.rootDocumentId(treeUri) }.getOrNull() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val formats = rememberFormats()

    var stack by remember(treeUri) { mutableStateOf(listOfNotNull(rootId?.let { it to label })) }
    var items by remember { mutableStateOf<List<SafItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var showNewFolder by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SafItem?>(null) }
    var deleteTarget by remember { mutableStateOf<SafItem?>(null) }
    var transferTarget by remember { mutableStateOf<Pair<SafItem, Boolean>?>(null) }
    var propertiesTarget by remember { mutableStateOf<SafItem?>(null) }
    var folderCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }

    val current = stack.lastOrNull()
    val canGoUp = stack.size > 1

    val msgImported = stringResource(R.string.browser_app_storage_imported)
    val msgCopied = stringResource(R.string.browser_app_storage_copied)
    val msgMoved = stringResource(R.string.browser_app_storage_moved)
    val msgNoApp = stringResource(R.string.browser_msg_no_app)

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val parentId = current?.first ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            var displayName = "imported_file"
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) displayName = c.getString(0)?.takeIf { it.isNotBlank() } ?: displayName
            }
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            repo.importUri(treeUri, parentId, uri, displayName, mime).fold(
                onSuccess = {
                    reloadKey++
                    snackbar.showSnackbar(msgImported)
                },
                onFailure = { snackbar.showSnackbar(it.message ?: "Import failed.") },
            )
            busy = false
        }
    }

    LaunchedEffect(treeUri, current?.first, showHidden, reloadKey) {
        val docId = current?.first
        if (docId == null) {
            loading = false
            error = "Invalid app storage URI."
            return@LaunchedEffect
        }
        loading = true
        error = null
        repo.list(treeUri, docId, showHidden).fold(
            onSuccess = {
                items = it
                folderCounts = emptyMap()
                loading = false
            },
            onFailure = {
                error = it.message ?: "Could not list app storage."
                loading = false
            },
        )
    }

    // Populates folder item counts lazily so directory rows show item counts without blocking listing.
    LaunchedEffect(treeUri, items, showHidden) {
        val dirs = items.filter { it.isDirectory }.take(200)
        if (dirs.isEmpty()) return@LaunchedEffect
        val counts = HashMap<String, Int>(dirs.size)
        for (dir in dirs) {
            val count = repo.countChildren(treeUri, dir.documentId, showHidden)
            if (count != null) {
                counts[dir.documentId] = count
                folderCounts = counts.toMap()
            }
        }
    }

    BackHandler(enabled = canGoUp) {
        stack = stack.dropLast(1)
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            current?.second ?: label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (stack.size > 1) {
                            Text(
                                stack.joinToString("/") { it.second },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (canGoUp) stack = stack.dropLast(1) else onBack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                    }
                },
                actions = {
                    IconButton(onClick = { showNewFolder = true }, enabled = current != null && !busy) {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = stringResource(R.string.browser_new_folder))
                    }
                    IconButton(onClick = { runCatching { importLauncher.launch(arrayOf("*/*")) } }, enabled = current != null && !busy) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = stringResource(R.string.browser_app_storage_import))
                    }
                    IconButton(onClick = { showHidden = !showHidden }) {
                        Icon(
                            if (showHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = stringResource(R.string.browser_show_hidden),
                        )
                    }
                    IconButton(onClick = { reloadKey++ }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.browser_retry))
                    }
                },
            )
        },
        floatingActionButton = {
            val activeClip = clip
            val parentId = current?.first
            if (activeClip != null && parentId != null && !busy) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallFloatingActionButton(onClick = { clipboard.clear() }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_clear_clipboard))
                    }
                    val n = activeClip.count
                    val pasteLabel = if (activeClip.mode == ClipMode.CUT) {
                        pluralStringResource(R.plurals.browser_paste_move, n, n)
                    } else {
                        pluralStringResource(R.plurals.browser_paste_copy, n, n)
                    }
                    ExtendedFloatingActionButton(
                        onClick = {
                            val move = activeClip.mode == ClipMode.CUT
                            scope.launch {
                                busy = true
                                val result = when (val src = activeClip.source) {
                                    is ClipSource.Local -> repo.importLocalPaths(treeUri, parentId, src.paths, move)
                                    is ClipSource.AppStorage -> {
                                        if (move && src.treeUri == treeUri && src.parentDocId == parentId) {
                                            Result.failure(IllegalArgumentException("Already in this folder."))
                                        } else {
                                            repo.transferSafItems(src.treeUri, src.items, treeUri, parentId, move)
                                        }
                                    }
                                    is ClipSource.Network -> {
                                        val server = filesGraph.network.findServer(src.serverId)
                                        if (server == null) {
                                            Result.failure(IllegalArgumentException("Server not found."))
                                        } else {
                                            filesGraph.network.exportToAppStorage(
                                                server,
                                                src.items,
                                                treeUri,
                                                parentId,
                                                move,
                                                repo,
                                                context.cacheDir,
                                            )
                                        }
                                    }
                                }
                                result.fold(
                                    onSuccess = {
                                        clipboard.pasted()
                                        reloadKey++
                                        snackbar.showSnackbar(if (move) msgMoved else msgCopied)
                                    },
                                    onFailure = { snackbar.showSnackbar(it.message ?: "Paste failed.") },
                                )
                                busy = false
                            }
                        },
                        icon = { Icon(Icons.Outlined.ContentPaste, contentDescription = null) },
                        text = { Text(pasteLabel) },
                        modifier = Modifier.semantics { contentDescription = pasteLabel },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            val body = Modifier.weight(1f).fillMaxWidth()
            when {
                loading -> LoadingPane(body, text = stringResource(R.string.browser_loading))
                error != null -> EmptyState(
                    icon = Icons.Outlined.ErrorOutline,
                    title = stringResource(R.string.browser_error_title),
                    body = error.orEmpty(),
                    modifier = body,
                    action = { Button(onClick = { reloadKey++ }) { Text(stringResource(R.string.browser_retry)) } },
                )
                items.isEmpty() -> EmptyState(
                    icon = Icons.Outlined.FolderOpen,
                    title = stringResource(R.string.browser_empty_title),
                    body = stringResource(R.string.browser_app_storage_empty_hint),
                    modifier = body,
                )
                else -> LazyColumn(
                    modifier = body,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                ) {
                    items(items, key = { it.documentId }) { item ->
                        var menu by remember { mutableStateOf(false) }
                        val subtitle = if (item.isDirectory) {
                            val countText = folderCounts[item.documentId]?.let {
                                pluralStringResource(R.plurals.browser_folder_items, it, it)
                            }
                            listOfNotNull(
                                countText,
                                if (item.lastModified > 0) formats.date(item.lastModified) else null,
                            ).joinToString(", ")
                        } else {
                            listOfNotNull(
                                if (item.size >= 0L) formats.shortSize(item.size) else null,
                                if (item.lastModified > 0) formats.date(item.lastModified) else null,
                            ).joinToString(", ")
                        }
                        FileRow(
                            title = item.name,
                            subtitle = subtitle,
                            selected = false,
                            onClick = {
                                if (item.isDirectory) {
                                    stack = stack + (item.documentId to item.name)
                                } else {
                                    runCatching { context.startActivity(repo.openIntent(item.uri, item.mimeType)) }
                                        .onFailure { scope.launch { snackbar.showSnackbar(msgNoApp) } }
                                }
                            },
                            onLongClick = { menu = true },
                            leading = { FileIcon(item.kind) },
                            trailing = {
                                Box {
                                    IconButton(onClick = { menu = true }) {
                                        Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_item_options, item.name))
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        if (!item.isDirectory) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_open_with)) },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    runCatching { context.startActivity(repo.openIntent(item.uri, item.mimeType)) }
                                                        .onFailure { scope.launch { snackbar.showSnackbar(msgNoApp) } }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_share)) },
                                                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    runCatching { context.startActivity(repo.shareIntent(item.uri, item.mimeType)) }
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_copy)) },
                                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                                            onClick = {
                                                menu = false
                                                current?.first?.let { parentId ->
                                                    clipboard.copyAppStorage(treeUri, parentId, listOf(item))
                                                }
                                            },
                                        )
                                        if (item.canWrite) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_cut)) },
                                                leadingIcon = { Icon(Icons.Outlined.ContentCut, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    current?.first?.let { parentId ->
                                                        clipboard.cutAppStorage(treeUri, parentId, listOf(item))
                                                    }
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_copy_to)) },
                                            leadingIcon = { Icon(Icons.Outlined.FileCopy, contentDescription = null) },
                                            onClick = {
                                                menu = false
                                                transferTarget = item to false
                                            },
                                        )
                                        if (item.canWrite) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_move_to)) },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    transferTarget = item to true
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.browser_properties)) },
                                            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                            onClick = {
                                                menu = false
                                                propertiesTarget = item
                                            },
                                        )
                                        if (item.canWrite) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_rename)) },
                                                leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    renameTarget = item
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_delete)) },
                                                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    deleteTarget = item
                                                },
                                            )
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showNewFolder && current != null) {
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_new_folder),
            initial = stringResource(R.string.browser_new_folder_default),
            confirm = stringResource(R.string.browser_create),
            onConfirm = { folderName ->
                showNewFolder = false
                scope.launch {
                    repo.createFolder(treeUri, current.first, folderName).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Could not create folder.") },
                    )
                }
            },
            onDismiss = { showNewFolder = false },
            validate = { if (it.isBlank()) emptyMsg else null },
            label = stringResource(R.string.browser_name_label),
            dismiss = stringResource(R.string.browser_cancel),
            selectExtension = true,
        )
    }

    renameTarget?.let { target ->
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_rename),
            initial = target.name,
            confirm = stringResource(R.string.browser_rename),
            onConfirm = { newName ->
                renameTarget = null
                scope.launch {
                    repo.rename(treeUri, target.documentId, newName).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Could not rename.") },
                    )
                }
            },
            onDismiss = { renameTarget = null },
            validate = { if (it.isBlank()) emptyMsg else null },
            label = stringResource(R.string.browser_name_label),
            dismiss = stringResource(R.string.browser_cancel),
            selectExtension = target.isDirectory,
        )
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.browser_app_storage_delete_title, target.name),
            text = stringResource(R.string.browser_app_storage_delete_body),
            confirm = stringResource(R.string.browser_delete_confirm),
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    repo.delete(treeUri, target.documentId).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Could not delete.") },
                    )
                }
            },
            onDismiss = { deleteTarget = null },
            dismiss = stringResource(R.string.browser_cancel),
        )
    }

    transferTarget?.let { (target, move) ->
        val blocked = if (target.isDirectory) setOf("$treeUri::${target.documentId}") else emptySet()
        FolderPickerDialog(
            title = stringResource(if (move) R.string.browser_move_to else R.string.browser_copy_to),
            startPath = StorageAccess.internalRoot,
            confirmLabel = stringResource(if (move) R.string.browser_move_here else R.string.browser_copy_here),
            onPick = {},
            onPickDestination = { dest ->
                transferTarget = null
                scope.launch {
                    busy = true
                    val res = when (dest) {
                        is StorageDestination.Local -> repo.exportItemsToLocal(treeUri, listOf(target), dest.path, move)
                        is StorageDestination.AppStorage -> repo.transferSafItems(treeUri, listOf(target), dest.treeUri, dest.documentId, move)
                        is StorageDestination.Network -> {
                            val server = filesGraph.network.findServer(dest.serverId)
                            if (server == null) {
                                Result.failure(IllegalArgumentException("Server not found."))
                            } else {
                                filesGraph.network.importFromAppStorage(
                                    server,
                                    dest.path,
                                    treeUri,
                                    listOf(target),
                                    move,
                                    repo,
                                    context.cacheDir,
                                )
                            }
                        }
                    }
                    res.fold(
                        onSuccess = {
                            if (move) reloadKey++
                            snackbar.showSnackbar(if (move) msgMoved else msgCopied)
                        },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Transfer failed.") },
                    )
                    busy = false
                }
            },
            onDismiss = { transferTarget = null },
            disallowed = blocked,
            showHidden = showHidden,
        )
    }

    propertiesTarget?.let { target ->
        val location = stack.joinToString("/") { it.second }
        AppStoragePropertiesDialog(
            treeUri = treeUri,
            item = target,
            location = location,
            onDismiss = { propertiesTarget = null },
        )
    }
}

// Properties dialog for a SAF file or folder with live recursive folder size calculation.
@Composable
private fun AppStoragePropertiesDialog(
    treeUri: String,
    item: SafItem,
    location: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val repo = remember(context) { FilesGraph.get(context).appStorage }
    val formats = rememberFormats()
    var stats by remember(item.documentId) { mutableStateOf<FolderStats?>(null) }

    LaunchedEffect(treeUri, item.documentId) {
        if (item.isDirectory) {
            stats = repo.folderStats(treeUri, item.documentId)
        }
    }

    val copyPath: (String) -> Unit = { value ->
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(item.name, value))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FileIcon(item.kind)
                Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider()
                val sizeText = when {
                    !item.isDirectory && item.size > 1024L ->
                        "${formats.size(item.size)} (${java.text.NumberFormat.getIntegerInstance().format(item.size)} bytes)"
                    !item.isDirectory && item.size >= 0L -> formats.size(item.size)
                    !item.isDirectory -> "—"
                    stats == null -> stringResource(R.string.browser_props_counting)
                    else -> formats.size(stats!!.bytes)
                }
                SafPropRow(stringResource(R.string.browser_props_size), sizeText)
                if (item.isDirectory) {
                    stats?.let { st ->
                        val filesCount = st.files.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val foldersCount = st.folders.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val filesText = pluralStringResource(R.plurals.browser_props_files, filesCount, filesCount)
                        val foldersText = pluralStringResource(R.plurals.browser_props_folders, foldersCount, foldersCount)
                        SafPropRow(
                            stringResource(R.string.browser_props_contains),
                            stringResource(R.string.browser_props_contains_value, filesText, foldersText),
                        )
                    }
                }
                SafPropRow(stringResource(R.string.browser_props_location), location) {
                    IconButton(onClick = { copyPath("$location/${item.name}") }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_path))
                    }
                }
                SafPropRow(
                    stringResource(R.string.browser_props_type),
                    when {
                        item.isDirectory -> stringResource(R.string.browser_props_folder)
                        else -> Archives.formatOf(item.name) ?: item.mimeType
                    },
                )
                if (item.lastModified > 0L) {
                    SafPropRow(stringResource(R.string.browser_props_modified), formats.dateTime(item.lastModified))
                }
                SafPropRow(
                    stringResource(R.string.browser_props_access),
                    stringResource(if (item.canWrite) R.string.browser_props_read_write else R.string.browser_props_read_only),
                )
                SafPropRow(
                    stringResource(R.string.browser_props_hidden),
                    stringResource(if (item.name.startsWith(".")) R.string.browser_yes else R.string.browser_no),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_close))
            }
        },
    )
}

@Composable
private fun SafPropRow(label: String, value: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        trailing?.invoke()
    }
}
