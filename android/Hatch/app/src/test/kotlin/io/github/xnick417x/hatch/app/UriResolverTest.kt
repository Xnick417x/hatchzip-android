package io.github.xnick417x.hatch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UriResolverTest {
    private val root = "/storage/emulated/0"

    @Test
    fun primaryDocumentsMapToInternalStorage() {
        assertEquals("$root/Download/game.zip", UriResolver.externalDocumentPath("primary:Download/game.zip", root))
        assertEquals(root, UriResolver.externalDocumentPath("primary:", root))
    }

    @Test
    fun cardDocumentsMapToTheirVolume() {
        assertEquals("/storage/1A2B-3C4D/games/a.7z", UriResolver.externalDocumentPath("1A2B-3C4D:games/a.7z", root))
    }

    @Test
    fun idsWithoutAVolumeAreNotPaths() {
        assertNull(UriResolver.externalDocumentPath("12345", root))
    }

    @Test
    fun sentNamesCannotEscapeTheFolder() {
        assertEquals("game.zip", UriResolver.safeName("../../game.zip"))
        assertEquals("game.zip", UriResolver.safeName("..\\x\\game.zip"))
        assertEquals("a_b.zip", UriResolver.safeName("a:b.zip"))
        assertEquals("archive", UriResolver.safeName("..."))
        assertEquals("hidden.zip", UriResolver.safeName(".hidden.zip"))
        val long = UriResolver.safeName("a".repeat(300) + ".tar.gz")
        assertEquals(200, long.length)
        assertEquals(true, long.endsWith(".tar.gz"))
        assertNull(UriResolver.externalDocumentPath("..:proc", "/storage/emulated/0"))
    }
}
