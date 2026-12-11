package io.github.xnick417x.hatch.files

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XapkBundleTest {
    @get:Rule val temp = TemporaryFolder()

    private val arm64Phone = DeviceMatchProfile(
        abis = listOf("arm64-v8a", "armeabi-v7a"),
        densityBucket = "xxhdpi",
        language = "en",
    )

    @Test
    fun packAndInspectSingleApkRoundTrip() {
        val apk = File(temp.root, "sample.apk").apply { writeBytes(ByteArray(256) { it.toByte() }) }
        val icon = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
        val out = File(temp.root, "sample_1.0.xapk")
        val meta = XapkPackMetadata(
            appName = "Sample App",
            packageName = "com.example.sample",
            versionName = "1.2.3",
            versionCode = 42L,
            minSdk = 24,
            targetSdk = 35,
        )

        val packed = XapkCodec.packXapk(listOf(apk), emptyList(), out, meta, icon).getOrThrow()
        assertTrue(packed.isFile)

        val info = XapkCodec.inspect(packed, arm64Phone).getOrThrow()
        assertEquals(PackageBundleFormat.XAPK, info.format)
        assertEquals("Sample App", info.appName)
        assertEquals("com.example.sample", info.packageName)
        assertEquals("1.2.3", info.versionName)
        assertEquals(42L, info.versionCode)
        assertEquals(24, info.minSdk)
        assertEquals(35, info.targetSdk)
        assertArrayEquals(icon, info.iconBytes)
        assertEquals(1, info.apks.size)
        assertEquals(SplitCategory.BASE, info.apks.first().category)
        assertTrue(info.apks.first().recommended)
        assertFalse(info.hasIncompatibleAbiOnly)
    }

    @Test
    fun packAndInspectMultiSplitWithObbMatchesDeviceProfile() {
        val base = File(temp.root, "base.apk").apply { writeText("base-apk") }
        val arm64 = File(temp.root, "split_config.arm64_v8a.apk").apply { writeText("arm64-apk") }
        val x86 = File(temp.root, "split_config.x86.apk").apply { writeText("x86-apk") }
        val xxhdpi = File(temp.root, "split_config.xxhdpi.apk").apply { writeText("xxhdpi-apk") }
        val mdpi = File(temp.root, "split_config.mdpi.apk").apply { writeText("mdpi-apk") }
        val langEn = File(temp.root, "split_config.en.apk").apply { writeText("en-apk") }
        val langFr = File(temp.root, "split_config.fr.apk").apply { writeText("fr-apk") }
        val obb = File(temp.root, "main.10.com.example.game.obb").apply { writeText("obb-payload") }

        val out = File(temp.root, "game.xapk")
        val meta = XapkPackMetadata("Demo Game", "com.example.game", "2.0", 10L)
        XapkCodec.packXapk(listOf(base, arm64, x86, xxhdpi, mdpi, langEn, langFr), listOf(obb), out, meta).getOrThrow()

        val info = XapkCodec.inspect(out, arm64Phone).getOrThrow()
        assertFalse(info.hasIncompatibleAbiOnly)
        assertEquals(7, info.apks.size)
        assertEquals(1, info.obbs.size)
        assertEquals("Android/obb/com.example.game/main.10.com.example.game.obb", info.obbs.first().installPath)

        val recommendedNames = info.apks.filter { it.recommended }.map { it.fileName }.toSet()
        assertEquals(
            setOf("base.apk", "split_config.arm64_v8a.apk", "split_config.xxhdpi.apk", "split_config.en.apk"),
            recommendedNames,
        )

        val extractDir = File(temp.root, "extracted")
        val selected = info.recommendedApkPaths + info.obbs.map { it.entryPath }
        val count = XapkCodec.extract(out, extractDir, selected).getOrThrow()
        assertEquals(5, count)
        assertTrue(File(extractDir, "base.apk").isFile)
        assertTrue(File(extractDir, "split_config.arm64_v8a.apk").isFile)
        assertFalse(File(extractDir, "split_config.x86.apk").exists())
        assertTrue(File(extractDir, "Android/obb/com.example.game/main.10.com.example.game.obb").isFile)
    }

    @Test
    fun detectsIncompatibleAbiOnlyAndSupportsApkmAndApks() {
        val apkm = File(temp.root, "x86only.apkm")
        ZipOutputStream(FileOutputStream(apkm)).use { zos ->
            zos.putNextEntry(ZipEntry("info.json"))
            zos.write("""{"pname":"com.example.x86","app_name":"X86 Only","release_version":"3.1","versioncode":31,"min_api":23}""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("base.apk"))
            zos.write("base".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("split_config.x86.apk"))
            zos.write("x86".toByteArray())
            zos.closeEntry()
        }

        val info = XapkCodec.inspect(apkm, arm64Phone).getOrThrow()
        assertEquals(PackageBundleFormat.APKM, info.format)
        assertEquals("X86 Only", info.appName)
        assertEquals("com.example.x86", info.packageName)
        assertEquals("3.1", info.versionName)
        assertEquals(31L, info.versionCode)
        assertTrue(info.hasIncompatibleAbiOnly)

        val apks = File(temp.root, "raw.apks")
        ZipOutputStream(FileOutputStream(apks)).use { zos ->
            zos.putNextEntry(ZipEntry("splits/base-master.apk"))
            zos.write("base".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("splits/base-arm64_v8a.apk"))
            zos.write("arm64".toByteArray())
            zos.closeEntry()
            // Malicious path traversal entry must be skipped safely during extraction.
            zos.putNextEntry(ZipEntry("../escape.txt"))
            zos.write("nope".toByteArray())
            zos.closeEntry()
        }
        val apksInfo = XapkCodec.inspect(apks, arm64Phone).getOrThrow()
        assertEquals(PackageBundleFormat.APKS, apksInfo.format)
        assertFalse(apksInfo.hasIncompatibleAbiOnly)
        assertEquals(2, apksInfo.apks.size)

        val outDir = File(temp.root, "safe_out")
        XapkCodec.extract(apks, outDir).getOrThrow()
        assertFalse(File(temp.root, "escape.txt").exists())
        assertTrue(File(outDir, "splits/base-master.apk").isFile)
    }
}
