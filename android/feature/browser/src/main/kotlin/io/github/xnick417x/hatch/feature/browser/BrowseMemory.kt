package io.github.xnick417x.hatch.feature.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Where each App Storage location and network server was left, kept for this run of the app, so reopening one from Home picks up in the same folder at the same scroll position. Only touched from the main thread.
internal object BrowseMemory {
    val safStacks = HashMap<String, List<Pair<String, String>>>()
    val safScroll = HashMap<String, HashMap<String, ScrollPosition>>()
    val remotePaths = HashMap<String, String>()
    // A folder a bookmark asked a server to open at; used once, ahead of the server's start folder.
    val remoteJumps = HashMap<String, String>()
    // Files a bookmark asked to open once their folder has listed: a phone path, a server path per server, a document per App Storage location.
    var localFileToOpen: String? = null
    val remoteFilesToOpen = HashMap<String, String>()
    val safFilesToOpen = HashMap<String, Pair<String, String>>()
    // Whether the pending file came from a Home bookmark, so closing it goes back to Home.
    var pendingReturnsHome = false
    val remoteScroll = HashMap<String, HashMap<String, ScrollPosition>>()
}

// A file opened from a Home bookmark sends the person back to Home once it is closed, or once it is handed to another app.
object BookmarkReturn {
    // Set by the app to leave the browser for Home.
    var goHome: (() -> Unit)? = null
    private var armed = false

    // True from the bookmark tap until the file is closed or can't be opened; the app covers the folder meanwhile, so it never flashes up.
    var covering by mutableStateOf(false)
        private set

    // Set as the file closes, so the fading cover shows no spinner on the way out.
    var leaving by mutableStateOf(false)
        private set

    internal fun startCovering() {
        leaving = false
        covering = true
    }

    internal fun arm() {
        armed = BrowseMemory.pendingReturnsHome
        BrowseMemory.pendingReturnsHome = false
    }

    // The file couldn't be opened: show the folder, where the reason is shown.
    internal fun disarm() {
        armed = false
        covering = false
    }

    // Gives up waiting, for a folder that never lists.
    fun giveUp() {
        BrowseMemory.pendingReturnsHome = false
        disarm()
    }

    internal fun fileClosed() {
        if (!armed) return
        armed = false
        leaving = true
        goHome?.invoke()
        covering = false
    }
}

// Where a server opens: a bookmark's folder first, else where it was left if that is inside its start folder, else the start folder.
internal fun remoteStartPath(serverId: String, initialPath: String?): String? {
    BrowseMemory.remoteJumps.remove(serverId)?.let { return it }
    val left = BrowseMemory.remotePaths[serverId]
    val initial = initialPath?.takeIf { it.isNotBlank() }?.let(io.github.xnick417x.hatch.files.RemotePaths::normalize) ?: return left
    val inside = left != null && (initial == "/" || left == initial || left.startsWith(initial.trimEnd('/') + "/"))
    return if (inside) left else initial
}

// Sets the folder a server or App Storage browser opens at next, so a bookmark lands where it points.
object BrowseStart {
    fun remote(serverId: String, path: String) {
        BrowseMemory.remoteJumps[serverId] = io.github.xnick417x.hatch.files.RemotePaths.normalize(path)
    }

    // [trail] runs from the App Storage root to the folder, as (document id, name) pairs.
    fun appStorage(treeUri: String, trail: List<Pair<String, String>>) {
        if (trail.isNotEmpty()) BrowseMemory.safStacks[treeUri] = trail
    }

    // The next listing of the file's folder opens [path] the way a tap would.
    fun localFile(path: String, returnHome: Boolean = false) {
        BrowseMemory.localFileToOpen = path
        BrowseMemory.pendingReturnsHome = returnHome
        if (returnHome) BookmarkReturn.startCovering()
    }

    fun remoteFile(serverId: String, path: String, returnHome: Boolean = false) {
        BrowseMemory.pendingReturnsHome = returnHome
        if (returnHome) BookmarkReturn.startCovering()
        val file = io.github.xnick417x.hatch.files.RemotePaths.normalize(path)
        BrowseMemory.remoteJumps[serverId] = io.github.xnick417x.hatch.files.RemotePaths.parent(file) ?: "/"
        BrowseMemory.remoteFilesToOpen[serverId] = file
    }

    // [trail] ends with the file; its folder is opened and then the file.
    fun appStorageFile(treeUri: String, trail: List<Pair<String, String>>, returnHome: Boolean = false) {
        if (trail.size < 2) return
        BrowseMemory.pendingReturnsHome = returnHome
        if (returnHome) BookmarkReturn.startCovering()
        val folder = trail.dropLast(1)
        BrowseMemory.safStacks[treeUri] = folder
        BrowseMemory.safFilesToOpen[treeUri] = folder.last().first to trail.last().first
    }
}
