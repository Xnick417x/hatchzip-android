package io.github.xnick417x.hatch.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import io.github.xnick417x.hatch.data.DataStoreSettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

// Opens a ZIP in Download, taps Extract here, and compares every file.
@RunWith(AndroidJUnit4::class)
class ExtractWalkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val pkg = context.packageName
    private val device = UiDevice.getInstance(instrumentation)
    private val dir = File("/storage/emulated/0/Download/hatch-walk")

    @Before
    fun setUp() {
        shell("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
        shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        runBlocking {
            DataStoreSettingsRepository(context).update {
                it.copy(onboardingDone = true, defaultAppHintShown = true)
            }
        }
        waitForSharedStorage()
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
        shell(
            "am start -W -a android.intent.action.VIEW -t application/zip " +
                "-d file://${archive.path} -n $pkg/io.github.xnick417x.hatch.app.MainActivity",
        )
        tap("Extract")
        tap("Extract here")
        // The panel's own Extract button is the lowest one on screen.
        scrollTo("Extract")
        val buttons = device.findObjects(By.text("Extract"))
        if (buttons.isEmpty()) fail("No Extract button in the panel. On screen: ${screenTexts()}")
        buttons.maxBy { it.visibleBounds.bottom }.click()

        val until = System.currentTimeMillis() + 120_000
        while (archive.exists() && System.currentTimeMillis() < until) Thread.sleep(250)
        assertFalse("The archive is still there after 2 minutes", archive.exists())
        Thread.sleep(1_000)
        val differ = files.filter { (path, bytes) ->
            val f = File(dir, path)
            !f.isFile || !f.readBytes().contentEquals(bytes)
        }.keys
        assertTrue("These files differ from the archive's: $differ", differ.isEmpty())
        val extra = dir.walkTopDown().filter { it.isFile }.count()
        assertEquals("Leftover files beside the output", files.size, extra)
    }

    private fun tap(text: String) {
        val found: UiObject2? = device.wait(Until.findObject(By.text(text)), TIMEOUT) ?: scrollTo(text)
        if (found == null) fail("\"$text\" never showed up. On screen: ${screenTexts()}")
        found!!.click()
    }

    // Scrolls the panel down when the text is below the visible area.
    private fun scrollTo(text: String): UiObject2? {
        device.wait(Until.findObject(By.text(text)), 5_000)?.let { return it }
        val list = device.findObject(By.scrollable(true)) ?: return null
        return list.scrollUntil(Direction.DOWN, Until.findObject(By.text(text)))
    }

    private fun screenTexts(): String {
        val dump = ByteArrayOutputStream().also { device.dumpWindowHierarchy(it) }.toString()
        return Regex("""text="([^"]+)"""").findAll(dump).map { it.groupValues[1] }.joinToString(" | ")
    }

    private fun shell(command: String): String = device.executeShellCommand(command)

    // MediaProvider refuses new files for a while after the emulator boots.
    private fun waitForSharedStorage() {
        val probe = File("/storage/emulated/0/Download/.hatch-walk-ready")
        val until = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < until) {
            if (runCatching { probe.writeText("ready"); probe.delete() }.isSuccess) return
            Thread.sleep(2_000)
        }
        throw AssertionError("Shared storage never became writable")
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

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
