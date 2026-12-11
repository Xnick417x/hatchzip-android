package io.github.xnick417x.hatch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class RunSnapshotsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aSavedSnapshotComesBackUntilDropped() {
        val runs = RunSnapshots(tmp.newFolder("runs"))
        runs.save("/d/Download/game.7z", "/d/Download/game", setOf("a.txt", "old"))
        assertEquals("/d/Download/game" to setOf("a.txt", "old"), runs.load("/d/Download/game.7z"))
        runs.drop("/d/Download/game.7z")
        assertNull(runs.load("/d/Download/game.7z"))
    }

    @Test
    fun anotherSpellingOfTheArchiveFindsTheSameSnapshot() {
        val real = tmp.newFolder("real")
        val link = File(tmp.root, "link")
        Files.createSymbolicLink(link.toPath(), real.toPath())
        File(real, "game.7z").writeText("x")
        val runs = RunSnapshots(tmp.newFolder("runs"))
        runs.save(File(link, "game.7z").path, "/out", emptySet())
        assertEquals("/out" to emptySet<String>(), runs.load(File(real, "game.7z").path))
    }

    @Test
    fun onlyTheNewestRunsAreKept() {
        val dir = tmp.newFolder("runs")
        val runs = RunSnapshots(dir)
        repeat(25) { i -> runs.save("/d/a$i.zip", "/d/a$i", emptySet()) }
        assertEquals(20, dir.listFiles()!!.size)
        assertEquals("/d/a24" to emptySet<String>(), runs.load("/d/a24.zip"))
    }
}
