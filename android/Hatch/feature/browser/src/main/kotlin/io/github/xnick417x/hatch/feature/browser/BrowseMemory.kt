package io.github.xnick417x.hatch.feature.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Where each App Storage place and server was left, this run.
internal object BrowseMemory {
    val safStacks = HashMap<String, List<Pair<String, String>>>()
    val safScroll = HashMap<String, HashMap<String, ScrollPosition>>()
    val remotePaths = HashMap<String, String>()
    // A bookmark's server folder, used once before the start folder.
    val remoteJumps = HashMap<String, String>()
    // Files a bookmark opens once their folder lists.
    var localFileToOpen: String? = null
    // An item to scroll to and tint once its folder lists.
    var localItemToReveal: String? = null
    val remoteFilesToOpen = HashMap<String, String>()
    val safFilesToOpen = HashMap<String, Pair<String, String>>()
    // Whether the pending file came from a Home bookmark.
    var pendingReturnsHome = false
    val remoteScroll = HashMap<String, HashMap<String, ScrollPosition>>()
}

// A bookmarked file returns to Home once closed or handed off.
object BookmarkReturn {
    // Set by the app to leave the browser for Home.
    var goHome: (() -> Unit)? = null
    private var armed = false

    // True until the file closes or fails; the folder stays covered.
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

// Server opens at: bookmark, else where left, else start folder.
internal fun remoteStartPath(serverId: String, initialPath: String?): String? {
    BrowseMemory.remoteJumps.remove(serverId)?.let { return it }
    val left = BrowseMemory.remotePaths[serverId]
    val initial = initialPath?.takeIf { it.isNotBlank() }?.let(io.github.xnick417x.hatch.files.RemotePaths::normalize) ?: return left
    val inside = left != null && (initial == "/" || left == initial || left.startsWith(initial.trimEnd('/') + "/"))
    return if (inside) left else initial
}

// The folder a server or App Storage browser opens next.
object BrowseStart {
    fun remote(serverId: String, path: String) {
        BrowseMemory.remoteJumps[serverId] = io.github.xnick417x.hatch.files.RemotePaths.normalize(path)
    }

    // App Storage trail from root, as (document id, name) pairs.
    fun appStorage(treeUri: String, trail: List<Pair<String, String>>) {
        if (trail.isNotEmpty()) BrowseMemory.safStacks[treeUri] = trail
    }

    // The next listing of the file's folder opens [path] the way a tap would.
    fun localFile(path: String, returnHome: Boolean = false) {
        BrowseMemory.localFileToOpen = path
        BrowseMemory.pendingReturnsHome = returnHome
        if (returnHome) BookmarkReturn.startCovering()
    }

    // The next listing of the item's folder scrolls to [path] and tints it.
    fun revealLocal(path: String) {
        BrowseMemory.localItemToReveal = path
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
