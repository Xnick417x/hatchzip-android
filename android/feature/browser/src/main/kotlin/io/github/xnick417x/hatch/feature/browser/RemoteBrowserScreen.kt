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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.ClipSource
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.RemoteFileItem
import io.github.xnick417x.hatch.files.RemotePaths
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.files.mimeTypeOf
import io.github.xnick417x.hatch.ui.components.Breadcrumbs
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.FileRow
import io.github.xnick417x.hatch.ui.components.FolderPickerDialog
import io.github.xnick417x.hatch.ui.components.LoadingPane
import io.github.xnick417x.hatch.ui.components.NameDialog
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.rememberFormats
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Remote FTP/FTPS/SFTP folder browser supporting full cross-storage transfers.
@Composable
fun RemoteBrowserScreen(
    serverId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val data = remember(context) { DataGraph.get(context) }
    val files = remember(context) { FilesGraph.get(context) }
    val servers by data.networkServers.servers.collectAsState(initial = emptyList())
    val server = remember(servers, serverId) { servers.firstOrNull { it.id == serverId } ?: files.network.findServer(serverId) }
    val clipboard = files.clipboard
    val clip by clipboard.content.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val formats = rememberFormats()

    var currentPath by remember(serverId) { mutableStateOf(server?.initialPath?.takeIf { it.isNotBlank() }?.let(RemotePaths::normalize)) }
    var items by remember { mutableStateOf<List<RemoteFileItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var showNewFolder by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<RemoteFileItem?>(null) }
    var deleteTarget by remember { mutableStateOf<RemoteFileItem?>(null) }
    var transferTarget by remember { mutableStateOf<Pair<RemoteFileItem, Boolean>?>(null) }
    var propertiesTarget by remember { mutableStateOf<RemoteFileItem?>(null) }

    val activePath = currentPath ?: "/"

    val msgUploaded = stringResource(R.string.browser_network_uploaded)
    val msgCopied = stringResource(R.string.browser_app_storage_copied)
    val msgMoved = stringResource(R.string.browser_app_storage_moved)
    val msgNoApp = stringResource(R.string.browser_msg_no_app)

    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val srv = server ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var name = "uploaded_file"
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0)?.takeIf { it.isNotBlank() } ?: name
                    }
                    val stageDir = File(context.cacheDir, "net_upload_${System.currentTimeMillis()}").apply { mkdirs() }
                    val tmp = File(stageDir, name)
                    try {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            tmp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                        } ?: throw java.io.IOException("Could not read selected file.")
                        files.network.uploadLocalPaths(srv, activePath, listOf(tmp.path), move = false).getOrThrow()
                    } finally {
                        stageDir.deleteRecursively()
                    }
                }
            }
            result.fold(
                onSuccess = {
                    reloadKey++
                    snackbar.showSnackbar(msgUploaded)
                },
                onFailure = { snackbar.showSnackbar(it.message ?: "Upload failed.") },
            )
            busy = false
        }
    }

    LaunchedEffect(server?.id, currentPath, showHidden, reloadKey) {
        val srv = server
        if (srv == null) {
            loading = false
            refreshing = false
            error = "Server not found."
            return@LaunchedEffect
        }
        if (!refreshing) loading = true
        error = null
        val targetPath = currentPath ?: run {
            val resolved = files.network.resolveInitialPath(srv)
            val start = resolved.getOrElse { err ->
                error = err.message ?: "Could not connect to server."
                loading = false
                refreshing = false
                return@LaunchedEffect
            }
            currentPath = start
            start
        }
        files.network.list(srv, targetPath, showHidden).fold(
            onSuccess = {
                items = it
                loading = false
                refreshing = false
            },
            onFailure = {
                error = it.message ?: "Could not list remote folder."
                loading = false
                refreshing = false
            },
        )
    }

    val canGoUp = RemotePaths.parent(activePath) != null
    BackHandler(enabled = canGoUp) {
        RemotePaths.parent(activePath)?.let { currentPath = it }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            server?.displayName ?: stringResource(R.string.browser_network_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            activePath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { RemotePaths.parent(activePath)?.let { currentPath = it } ?: onBack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                    }
                },
                actions = {
                    IconButton(onClick = { showNewFolder = true }, enabled = server != null && !busy) {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = stringResource(R.string.browser_new_folder))
                    }
                    IconButton(onClick = { runCatching { uploadLauncher.launch(arrayOf("*/*")) } }, enabled = server != null && !busy) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = stringResource(R.string.browser_network_upload))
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
            val srv = server
            if (activeClip != null && srv != null && !busy) {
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
                                val res = when (val src = activeClip.source) {
                                    is ClipSource.Local -> files.network.uploadLocalPaths(srv, activePath, src.paths, move)
                                    is ClipSource.AppStorage -> files.network.importFromAppStorage(
                                        srv,
                                        activePath,
                                        src.treeUri,
                                        src.items,
                                        move,
                                        files.appStorage,
                                        context.cacheDir,
                                    )
                                    is ClipSource.Network -> {
                                        val srcSrv = files.network.findServer(src.serverId)
                                        if (srcSrv == null) {
                                            Result.failure(IllegalArgumentException("Source server not found."))
                                        } else if (move && srcSrv.id == srv.id && RemotePaths.normalize(src.parentPath) == RemotePaths.normalize(activePath)) {
                                            Result.failure(IllegalArgumentException("Already in this folder."))
                                        } else {
                                            files.network.transferRemoteItems(srcSrv, src.items, srv, activePath, move, context.cacheDir)
                                        }
                                    }
                                }
                                res.fold(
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
            if (server != null) {
                Breadcrumbs(
                    segments = RemotePaths.crumbs(activePath, server.displayName),
                    onClick = { currentPath = it },
                )
                HorizontalDivider()
            }
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    reloadKey++
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                when {
                    loading -> LoadingPane(Modifier.fillMaxSize(), text = stringResource(R.string.browser_network_connecting))
                    error != null -> EmptyState(
                        icon = Icons.Outlined.ErrorOutline,
                        title = stringResource(R.string.browser_error_title),
                        body = error.orEmpty(),
                        modifier = Modifier.fillMaxSize(),
                        action = { Button(onClick = { reloadKey++ }) { Text(stringResource(R.string.browser_retry)) } },
                    )
                    items.isEmpty() -> EmptyState(
                        icon = Icons.Outlined.FolderOpen,
                        title = stringResource(R.string.browser_empty_title),
                        body = stringResource(R.string.browser_network_empty_folder),
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                    ) {
                        items(items, key = { it.path }) { item ->
                            var menu by remember { mutableStateOf(false) }
                            val subtitle = buildList {
                                if (!item.isDirectory) add(formats.shortSize(item.size))
                                if (item.lastModified > 0L) add(formats.date(item.lastModified))
                                if (item.permissions.isNotBlank()) add(item.permissions)
                            }.joinToString(" · ")
                            FileRow(
                                title = item.name,
                                subtitle = subtitle,
                                selected = false,
                                onClick = {
                                    if (item.isDirectory) {
                                        currentPath = item.path
                                    } else {
                                        val srv = server ?: return@FileRow
                                        scope.launch {
                                            busy = true
                                            files.network.downloadToCache(srv, item, context.cacheDir).fold(
                                                onSuccess = { downloaded ->
                                                    if (!files.opener.openWith(downloaded.path, mimeTypeOf(item.name))) {
                                                        snackbar.showSnackbar(msgNoApp)
                                                    }
                                                },
                                                onFailure = { snackbar.showSnackbar(it.message ?: "Download failed.") },
                                            )
                                            busy = false
                                        }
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
                                                        val srv = server ?: return@DropdownMenuItem
                                                        scope.launch {
                                                            busy = true
                                                            files.network.downloadToCache(srv, item, context.cacheDir).fold(
                                                                onSuccess = { downloaded ->
                                                                    if (!files.opener.openWith(downloaded.path, "*/*")) {
                                                                        snackbar.showSnackbar(msgNoApp)
                                                                    }
                                                                },
                                                                onFailure = { snackbar.showSnackbar(it.message ?: "Download failed.") },
                                                            )
                                                            busy = false
                                                        }
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.browser_share)) },
                                                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                                    onClick = {
                                                        menu = false
                                                        val srv = server ?: return@DropdownMenuItem
                                                        scope.launch {
                                                            busy = true
                                                            files.network.downloadToCache(srv, item, context.cacheDir).fold(
                                                                onSuccess = { downloaded -> files.opener.share(listOf(downloaded.path)) },
                                                                onFailure = { snackbar.showSnackbar(it.message ?: "Download failed.") },
                                                            )
                                                            busy = false
                                                        }
                                                    },
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_copy)) },
                                                leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    server?.let { clipboard.copyNetwork(it.id, activePath, listOf(item)) }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_cut)) },
                                                leadingIcon = { Icon(Icons.Outlined.ContentCut, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    server?.let { clipboard.cutNetwork(it.id, activePath, listOf(item)) }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_copy_to)) },
                                                leadingIcon = { Icon(Icons.Outlined.FileCopy, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    transferTarget = item to false
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_move_to)) },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    transferTarget = item to true
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.browser_properties)) },
                                                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                                onClick = {
                                                    menu = false
                                                    propertiesTarget = item
                                                },
                                            )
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
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewFolder && server != null) {
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_new_folder),
            initial = stringResource(R.string.browser_new_folder_default),
            confirm = stringResource(R.string.browser_create),
            onConfirm = { name ->
                showNewFolder = false
                scope.launch {
                    busy = true
                    files.network.createFolder(server, activePath, name).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Could not create folder.") },
                    )
                    busy = false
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
        val srv = server ?: return@let
        val emptyMsg = stringResource(R.string.browser_name_empty)
        NameDialog(
            title = stringResource(R.string.browser_rename),
            initial = target.name,
            confirm = stringResource(R.string.browser_rename),
            onConfirm = { newName ->
                renameTarget = null
                scope.launch {
                    busy = true
                    files.network.rename(srv, target.path, newName).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Could not rename.") },
                    )
                    busy = false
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
        val srv = server ?: return@let
        ConfirmDialog(
            title = stringResource(R.string.browser_network_delete_item_title, target.name),
            text = stringResource(R.string.browser_network_delete_item_body),
            confirm = stringResource(R.string.browser_delete_confirm),
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    busy = true
                    files.network.delete(srv, listOf(target)).fold(
                        onSuccess = { reloadKey++ },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Could not delete.") },
                    )
                    busy = false
                }
            },
            onDismiss = { deleteTarget = null },
            dismiss = stringResource(R.string.browser_cancel),
        )
    }

    transferTarget?.let { (target, move) ->
        val srv = server ?: return@let
        val blocked = if (target.isDirectory) setOf("${srv.id}::${target.path}") else emptySet()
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
                        is StorageDestination.Local -> files.network.downloadToLocal(srv, listOf(target), dest.path, move)
                        is StorageDestination.AppStorage -> files.network.exportToAppStorage(
                            srv,
                            listOf(target),
                            dest.treeUri,
                            dest.documentId,
                            move,
                            files.appStorage,
                            context.cacheDir,
                        )
                        is StorageDestination.Network -> {
                            val dstSrv = files.network.findServer(dest.serverId)
                            if (dstSrv == null) {
                                Result.failure(IllegalArgumentException("Destination server not found."))
                            } else {
                                files.network.transferRemoteItems(srv, listOf(target), dstSrv, dest.path, move, context.cacheDir)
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
        RemotePropertiesDialog(
            server = server,
            item = target,
            onDismiss = { propertiesTarget = null },
        )
    }
}

@Composable
private fun RemotePropertiesDialog(
    server: NetworkServer?,
    item: RemoteFileItem,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val formats = rememberFormats()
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
                if (!item.isDirectory) {
                    val sizeText = if (item.size > 1024L) {
                        "${formats.size(item.size)} (${java.text.NumberFormat.getIntegerInstance().format(item.size)} bytes)"
                    } else {
                        formats.size(item.size)
                    }
                    RemotePropRow(stringResource(R.string.browser_props_size), sizeText)
                }
                RemotePropRow(stringResource(R.string.browser_props_location), item.path) {
                    IconButton(onClick = { copyPath(item.path) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_path))
                    }
                }
                if (server != null) {
                    RemotePropRow(stringResource(R.string.browser_network_server_label), "${server.displayName} (${server.endpointLabel})")
                }
                RemotePropRow(
                    stringResource(R.string.browser_props_type),
                    if (item.isDirectory) stringResource(R.string.browser_props_folder)
                    else Archives.formatOf(item.name) ?: mimeTypeOf(item.name),
                )
                if (item.lastModified > 0L) {
                    RemotePropRow(stringResource(R.string.browser_props_modified), formats.dateTime(item.lastModified))
                }
                if (item.permissions.isNotBlank()) {
                    RemotePropRow(stringResource(R.string.browser_network_permissions), item.permissions)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_close)) }
        },
    )
}

@Composable
private fun RemotePropRow(label: String, value: String, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        trailing?.invoke()
    }
}
