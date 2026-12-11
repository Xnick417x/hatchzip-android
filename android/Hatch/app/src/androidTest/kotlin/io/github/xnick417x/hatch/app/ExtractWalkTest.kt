package io.github.xnick417x.hatch.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

// Opens a ZIP in Download, taps Extract here, and compares every file.
@RunWith(AndroidJUnit4::class)
class ExtractWalkTest : WalkBase() {
    private val dir = File("/storage/emulated/0/Download/hatch-walk")

    @Before
    fun setUp() {
        prepare()
        dir.deleteRecursively()
        dir.mkdirs()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun extractHereFromTheArchiveScreen() {
        val archive = File(dir, "walk.zip")
        val files = writeZip(archive)
        openArchive(archive, "application/zip")
        extractHere()
        assertTrue("The archive is still there after 2 minutes", waitUntilGone(archive, 120_000))
        Thread.sleep(1_000)
        val differ = files.filter { (path, bytes) ->
            val f = File(dir, path)
            !f.isFile || !f.readBytes().contentEquals(bytes)
        }.keys
        assertTrue("These files differ from the archive's: $differ", differ.isEmpty())
        val extra = dir.walkTopDown().filter { it.isFile }.count()
        assertEquals("Leftover files beside the output", files.size, extra)
    }

    private fun writeZip(file: File): Map<String, ByteArray> {
        val random = Random(7)
        val files = linkedMapOf<String, ByteArray>()
        for (i in 0 until 40) {
            val size = when (i % 4) {
                0 -> 0
                1 -> 1 + random.nextInt(4096)
                2 -> 64 * 1024 + random.nextInt(64 * 1024)
                else -> 1024 * 1024 + random.nextInt(512 * 1024)
            }
            val bytes = if (i % 2 == 0) random.nextBytes(size) else ByteArray(size) { (it % 251).toByte() }
            files["walk/folder${i % 3}/sub ${i % 5}/file $i.bin"] = bytes
        }
        ZipOutputStream(file.outputStream()).use { zip ->
            files.entries.forEachIndexed { i, (path, bytes) ->
                val entry = ZipEntry(path)
                if (i % 3 == 0) {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.compressedSize = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return files
    }
}
