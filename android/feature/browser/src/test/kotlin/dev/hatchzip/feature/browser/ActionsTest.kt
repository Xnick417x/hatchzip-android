package dev.hatchzip.feature.browser

import dev.hatchzip.files.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionsTest {
    private fun actions(vararg items: dev.hatchzip.files.FileItem, busy: Set<String> = emptySet(), writable: Boolean = true, engine: Boolean = true, dual: Boolean = false) =
        availableActions(items.toList(), busy, writable, engine, dual).associate { it.action to it.enabled }

    @Test
    fun archivesOfferOpeningAndExtracting() {
        val a = actions(file("/x/a.zip", kind = FileKind.ARCHIVE))
        assertEquals(true, a[ItemAction.OPEN_ARCHIVE])
        assertEquals(true, a[ItemAction.EXTRACT_HERE])
        assertFalse(ItemAction.OPEN_AS_ARCHIVE in a)
    }

    @Test
    fun zipBasedFormatsCanBeOpenedAsArchives() {
        val a = actions(file("/x/app.apk", kind = FileKind.APK))
        assertEquals(true, a[ItemAction.OPEN_AS_ARCHIVE])
        assertFalse(ItemAction.EXTRACT_HERE in a)
    }

    @Test
    fun extractNeedsEveryItemToBeAnArchive() {
        val a = actions(file("/x/a.zip", kind = FileKind.ARCHIVE), file("/x/b.txt"))
        assertFalse(ItemAction.EXTRACT_HERE in a)
        assertFalse(ItemAction.RENAME in a)
    }

    @Test
    fun withoutTheEngineArchiveActionsAreOff() {
        val a = actions(file("/x/a.zip", kind = FileKind.ARCHIVE), engine = false)
        assertEquals(false, a[ItemAction.OPEN_ARCHIVE])
        assertEquals(false, a[ItemAction.EXTRACT_HERE])
    }

    @Test
    fun busyOrReadOnlyItemsCanBeCopiedButNotChanged() {
        val busy = actions(file("/x/a.zip", kind = FileKind.ARCHIVE), busy = setOf("/x/a.zip"))
        assertEquals(true, busy[ItemAction.COPY])
        assertEquals(false, busy[ItemAction.DELETE])
        assertEquals(false, busy[ItemAction.CUT])
        assertEquals(false, busy[ItemAction.RENAME])
        val readOnly = actions(file("/x/a.txt"), writable = false)
        assertEquals(false, readOnly[ItemAction.DELETE])
        assertEquals(false, readOnly[ItemAction.COMPRESS])
        assertEquals(true, readOnly[ItemAction.COPY_TO])
    }

    @Test
    fun foldersCanBeBookmarkedButNotShared() {
        val a = actions(folder("/x/f"), dual = true)
        assertTrue(ItemAction.BOOKMARK in a)
        assertTrue(ItemAction.OPEN_IN_OTHER_PANE in a)
        assertFalse(ItemAction.SHARE in a)
        assertFalse(ItemAction.OPEN_WITH in a)
    }
}
