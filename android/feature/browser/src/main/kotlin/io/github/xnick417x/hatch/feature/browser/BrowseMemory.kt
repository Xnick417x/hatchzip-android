package io.github.xnick417x.hatch.feature.browser

// Where each App Storage location and network server was left, kept for this run of the app, so reopening one from Home picks up in the same folder at the same scroll position. Only touched from the main thread.
internal object BrowseMemory {
    val safStacks = HashMap<String, List<Pair<String, String>>>()
    val safScroll = HashMap<String, HashMap<String, ScrollPosition>>()
    val remotePaths = HashMap<String, String>()
    val remoteScroll = HashMap<String, HashMap<String, ScrollPosition>>()
}
