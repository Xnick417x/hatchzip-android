package io.github.xnick417x.hatch.engine

import java.util.concurrent.ConcurrentHashMap

// The extract screen's "Open folder when done" for one extraction, by archive path; without an entry the Settings choice applies.
object OpenWhenDone {
    private val choices = ConcurrentHashMap<String, Boolean>()

    fun set(archive: String, open: Boolean) {
        choices[archive] = open
    }

    fun take(archive: String, default: Boolean): Boolean = choices.remove(archive) ?: default
}
