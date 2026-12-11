package io.github.xnick417x.hatch.files

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemRootFallbackTest {
    private val sampleMounts = sequenceOf(
        "/dev/block/dm-0 / ext4 ro 0 0",
        "tmpfs /apex tmpfs rw 0 0",
        "/dev/block/loop1 /apex/com.android.art ext4 ro 0 0",
        "/dev/block/dm-1 /system_ext ext4 ro 0 0",
        "/dev/block/dm-2 /vendor ext4 ro 0 0",
        "fuse /storage/emulated/0 fuse rw 0 0",
        "vfat /storage/1234-ABCD vfat rw 0 0",
    )

    @Test
    fun `extracts direct children of root from mount table`() {
        val children = LocalFileRepository.fallbackChildNamesFromMounts("/", sampleMounts)
        assertEquals(setOf("apex", "system_ext", "vendor", "storage"), children)
    }

    @Test
    fun `extracts direct children of storage and apex from mount table`() {
        assertEquals(
            setOf("emulated", "1234-ABCD"),
            LocalFileRepository.fallbackChildNamesFromMounts("/storage", sampleMounts),
        )
        assertEquals(
            setOf("0"),
            LocalFileRepository.fallbackChildNamesFromMounts("/storage/emulated", sampleMounts),
        )
        assertEquals(
            setOf("com.android.art"),
            LocalFileRepository.fallbackChildNamesFromMounts("/apex", sampleMounts),
        )
    }
}
