package io.github.xnick417x.hatch.ui.components

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FreeFolderNameTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun anUnusedNameIsKept() {
        assertEquals("game", freeFolderName(tmp.root.path, "game"))
    }

    @Test
    fun aTakenNameGetsTheNextFreeNumber() {
        File(tmp.root, "game").mkdir()
        File(tmp.root, "game (2)").mkdir()
        assertEquals("game (3)", freeFolderName(tmp.root.path, "game"))
    }

    @Test
    fun aFileTakesTheNameToo() {
        File(tmp.root, "game").writeText("")
        assertEquals("game (2)", freeFolderName(tmp.root.path, "game"))
    }
}
