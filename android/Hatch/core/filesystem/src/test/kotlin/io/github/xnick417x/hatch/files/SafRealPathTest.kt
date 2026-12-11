package io.github.xnick417x.hatch.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafRealPathTest {
    private val nothingExists: (String) -> Boolean = { false }

    @Test
    fun termuxDocumentIdsAreTheirPaths() {
        val id = "/data/data/com.termux/files/home/projects/a.patch"
        assertEquals(id, SafRealPath.of("com.termux.documents", id, nothingExists))
    }

    @Test
    fun externalStorageIdsMapToStorageFolders() {
        val a = "com.android.externalstorage.documents"
        assertEquals("/storage/emulated/0/Download/x.txt", SafRealPath.of(a, "primary:Download/x.txt", nothingExists))
        assertEquals("/storage/emulated/0", SafRealPath.of(a, "primary:", nothingExists))
        assertEquals("/storage/1A2B-3C4D/Music", SafRealPath.of(a, "1A2B-3C4D:Music", nothingExists))
        assertEquals("/storage/emulated/0/Documents/notes", SafRealPath.of(a, "home:notes", nothingExists))
        assertNull(SafRealPath.of(a, "raw:/whatever", nothingExists))
    }

    @Test
    fun otherProvidersOnlyWithARealAbsolutePath() {
        assertEquals("/storage/emulated/0/x", SafRealPath.of("org.example.docs", "/storage/emulated/0/x") { true })
        assertEquals("/data/data/org.example/files/a", SafRealPath.of("org.example.docs", "/data/data/org.example/files/a", nothingExists))
        assertNull(SafRealPath.of("org.example.docs", "/somewhere/else", nothingExists))
        assertNull(SafRealPath.of("org.example.docs", "doc:1234", nothingExists))
        assertNull(SafRealPath.of(null, "/data/data/org.example/a", nothingExists))
    }
}
