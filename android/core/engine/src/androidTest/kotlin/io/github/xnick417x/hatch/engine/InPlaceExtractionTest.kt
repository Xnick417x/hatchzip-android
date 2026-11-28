package io.github.xnick417x.hatch.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Real extractions through the native engine on a device: in the app's folder on shared storage, which Android serves through FUSE, and in its private folder on the internal file system. Every file is compared byte for byte and the archive must be gone afterwards.
@RunWith(AndroidJUnit4::class)
class InPlaceExtractionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var backend: NativeEngineBackend
    private val dirs = mutableListOf<File>()

    @Before
    fun setUp() {
        backend = NativeEngineBackend()
        val info = backend.init(File(context.filesDir, "engine-test").path).getOrThrow()
        assertTrue(info.version.isNotEmpty())
    }

    @After
    fun tearDown() {
        dirs.forEach { it.deleteRecursively() }
    }

    private fun scratch(base: File, name: String): File =
        File(base, "$name-${System.nanoTime()}").apply { mkdirs() }.also { dirs += it }

    // A ZIP of [count] files, some stored and some deflated, a few large enough to span batches.
    private fun makeZip(dir: File, count: Int = 40): Pair<File, Map<String, ByteArray>> {
        val files = linkedMapOf<String, ByteArray>()
        val zip = File(dir, "game.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            out.putNextEntry(ZipEntry("game/"))
            out.closeEntry()
            for (i in 0 until count) {
                val size = if (i % 10 == 0) 3_000_000 else 20_000 + i * 913
                val data = ByteArray(size) { n -> ((n * 31 + i * 7) xor (n shr 8)).toByte() }
                val name = "game/part${i / 10}/file$i.bin"
                val entry = ZipEntry(name)
                if (i % 2 == 0) {
                    val crc = CRC32().apply { update(data) }
                    entry.method = ZipEntry.STORED
                    entry.size = data.size.toLong()
                    entry.compressedSize = data.size.toLong()
                    entry.crc = crc.value
                }
                out.putNextEntry(entry)
                out.write(data)
                out.closeEntry()
                files[name] = data
            }
        }
        return zip to files
    }

    private fun assertExtracted(out: File, files: Map<String, ByteArray>) {
        for ((name, data) in files) {
            val f = File(out, name)
            assertTrue("$name missing", f.isFile)
            assertArrayEquals("$name differs", data, f.readBytes())
        }
    }

    private fun repository() = EngineTaskRepository(backend, stateFile = null)

    private fun extract(dir: File) = runBlocking {
        val (zip, files) = makeZip(dir)
        val out = File(dir, "out")
        val tasks = repository()
        val id = tasks.submit(
            TaskRequest.Extract(zip.path, out.path, keepFree = 0, verifyFirst = false, keepArchive = false, password = null, here = false),
            zip.name,
        )
        val done = withTimeout(180_000) { tasks.tasks.first { list -> list.any { it.id == id && !it.phase.isActive } } }
        val task = done.first { it.id == id }
        assertEquals(task.message, TaskPhase.EXTRACTED, task.phase)
        assertExtracted(out, files)
        assertFalse("the archive is used up", zip.exists())
        assertFalse(File(zip.path + ".hatchzip").exists())
    }

    @Test
    fun extractsInPlaceOnSharedStorage() {
        extract(scratch(context.getExternalFilesDir(null)!!, "fuse"))
    }

    @Test
    fun extractsInPlaceOnInternalStorage() {
        extract(scratch(context.filesDir, "internal"))
    }

    @Test
    fun aPausedExtractionContinuesFromItsJournal() = runBlocking {
        val dir = scratch(context.getExternalFilesDir(null)!!, "resume")
        val (zip, files) = makeZip(dir, count = 60)
        val out = File(dir, "out")
        val tasks = repository()
        val request = TaskRequest.Extract(zip.path, out.path, keepFree = 0, verifyFirst = false, keepArchive = false, password = null, here = false)
        val id = tasks.submit(request, zip.name)
        // Pause as soon as it is working; the journal keeps what is done.
        withTimeout(60_000) { tasks.tasks.first { l -> l.any { it.id == id && (it.phase == TaskPhase.WORKING || !it.phase.isActive) } } }
        tasks.pause(id)
        val paused = withTimeout(60_000) { tasks.tasks.first { l -> l.any { it.id == id && !it.phase.isActive } } }.first { it.id == id }
        if (paused.phase == TaskPhase.PAUSED) {
            assertTrue(File(zip.path + ".hatchzip").exists())
            assertEquals(out.path, backend.progressOf(zip.path).getOrThrow()?.output)
            tasks.resume(id)
            val finished = withTimeout(180_000) {
                tasks.tasks.first { l -> l.any { it.request.archive == zip.path && it.phase == TaskPhase.EXTRACTED || it.phase == TaskPhase.FAILED } }
            }
            assertTrue(finished.any { it.phase == TaskPhase.EXTRACTED })
        } else {
            // A fast device can finish before the pause lands.
            assertEquals(TaskPhase.EXTRACTED, paused.phase)
        }
        assertExtracted(out, files)
        assertFalse(zip.exists())
    }

    @Test
    fun keepingTheArchiveLeavesItUnchanged() = runBlocking {
        val dir = scratch(context.getExternalFilesDir(null)!!, "keep")
        val (zip, files) = makeZip(dir, count = 12)
        val before = zip.readBytes()
        val out = File(dir, "out")
        val tasks = repository()
        val id = tasks.submit(TaskRequest.Extract(zip.path, out.path, 0, false, true, null, false), zip.name)
        val task = withTimeout(120_000) { tasks.tasks.first { l -> l.any { it.id == id && !it.phase.isActive } } }.first { it.id == id }
        assertEquals(task.message, TaskPhase.EXTRACTED, task.phase)
        assertExtracted(out, files)
        assertArrayEquals(before, zip.readBytes())
    }

    @Test
    fun openingListsFoldersAndPlansSpace() = runBlocking {
        val dir = scratch(context.getExternalFilesDir(null)!!, "open")
        val (zip, _) = makeZip(dir, count = 20)
        val archives = EngineArchiveRepository(backend, EngineInfo("test", false))
        val opened = archives.open(zip.path) as OpenResult.Opened
        opened.session.use { s ->
            assertEquals("zip", s.info.format)
            assertEquals(20L, s.info.fileCount)
            val top = s.list("").getOrThrow()
            assertEquals(listOf("game"), top.map { it.name })
            val plan = s.plan(File(dir, "out").path, keepArchive = false, keepFree = 0).getOrThrow()
            assertTrue(plan.fits)
            assertTrue(plan.reclaims)
        }
    }
}
