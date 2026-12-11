package io.github.xnick417x.hatch.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FolderSizeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun fill(dir: File, count: Int) {
        dir.mkdirs()
        repeat(count) { File(dir, "$it.bin").writeBytes(ByteArray(10)) }
    }

    @Test
    fun `a quick measure gives up on a big folder and a full one counts it all`() = runBlocking {
        val files = LocalFileRepository(quickNodes = 5)
        val dir = File(tmp.root, "big").also { fill(it, 20) }
        assertNull(files.measureFolderSize(dir.path, quick = true))
        assertNull(files.cachedFolderSize(dir.path))
        assertEquals(200L, files.measureFolderSize(dir.path))
        assertEquals(200L, files.cachedFolderSize(dir.path))
    }

    @Test
    fun `a change deep inside drops the sizes of the folders above`() = runBlocking {
        val files = LocalFileRepository()
        val top = File(tmp.root, "top")
        val inner = File(top, "a/b").also { fill(it, 2) }
        val other = File(tmp.root, "to").also { fill(it, 1) }
        files.measureFolderSize(top.path)
        files.measureFolderSize(other.path)
        files.invalidateFolderSizes(inner.path)
        assertNull(files.cachedFolderSize(top.path))
        assertEquals(10L, files.cachedFolderSize(other.path))
    }
}
