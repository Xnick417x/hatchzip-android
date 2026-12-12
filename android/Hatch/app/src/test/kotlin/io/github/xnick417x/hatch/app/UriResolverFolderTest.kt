package io.github.xnick417x.hatch.app

import android.net.Uri
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UriResolverFolderTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun documentIdsComeFromEachUriShape() {
        assertEquals("primary:Download", UriResolver.documentIdOf(listOf("document", "primary:Download")))
        assertEquals("primary:Download", UriResolver.documentIdOf(listOf("tree", "primary:Download")))
        assertEquals("primary:Download/games", UriResolver.documentIdOf(listOf("tree", "primary:Download", "document", "primary:Download/games")))
        assertEquals("1A2B-3C4D:", UriResolver.documentIdOf(listOf("root", "1A2B-3C4D")))
        assertNull(UriResolver.documentIdOf(listOf("document")))
        assertNull(UriResolver.documentIdOf(listOf("search", "x")))
        assertNull(UriResolver.documentIdOf(listOf("document", "")))
    }

    @Test
    fun aFileUriOfAFolderIsThatFolder() {
        val dir = File(Environment.getExternalStorageDirectory(), "shown").apply { mkdirs() }
        assertEquals(dir.path, UriResolver.folderOf(context, Uri.fromFile(dir)))
    }

    @Test
    fun aFileIsNotAFolder() {
        val file = File(tmp.root, "game.zip").apply { writeText("") }
        assertNull(UriResolver.folderOf(context, Uri.fromFile(file)))
        assertNull(UriResolver.folderOf(context, Uri.fromFile(File(tmp.root, "missing"))))
    }

    @Test
    fun storageProviderTreesAndDocumentsMapToFolders() {
        val root = Environment.getExternalStorageDirectory()
        val download = File(root, "Download").apply { mkdirs() }
        val authority = "com.android.externalstorage.documents"
        val tree = Uri.parse("content://$authority/tree/primary%3ADownload")
        assertEquals(download.path, UriResolver.folderOf(context, tree))
        val document = Uri.parse("content://$authority/document/primary%3ADownload")
        assertEquals(download.path, UriResolver.folderOf(context, document))
        val volume = Uri.parse("content://$authority/root/primary")
        assertEquals(File(root.path).normalize().path, UriResolver.folderOf(context, volume))
    }

    @Test
    fun pathsAreNormalised() {
        val dir = File(Environment.getExternalStorageDirectory(), "shown").apply { mkdirs() }
        File(dir, "inner").mkdirs()
        assertEquals(dir.path, UriResolver.folderOf(context, Uri.fromFile(File(dir, "inner/.."))))
    }

    @Test
    fun hatchZipsOwnFilesAreNotShown() {
        val own = context.filesDir.apply { mkdirs() }
        assertNull(UriResolver.folderOf(context, Uri.fromFile(own)))
        assertNull(UriResolver.folderOf(context, Uri.fromFile(File(context.applicationInfo.dataDir))))
    }

    @Test
    fun foldersOutsideSharedStorageAreNotShown() {
        val outside = File(tmp.root, "outside").apply { mkdirs() }
        assertNull(UriResolver.folderOf(context, Uri.fromFile(outside)))
        assertNull(UriResolver.folderOf(context, Uri.fromFile(File("/proc"))))
        val appData = File(Environment.getExternalStorageDirectory(), "Android/data/some.app").apply { mkdirs() }
        assertNull(UriResolver.folderOf(context, Uri.fromFile(appData)))
    }

    @Test
    fun downloadsFolderIdsWithoutAMediaRowAreNotFolders() {
        val uri = Uri.parse("content://com.android.providers.downloads.documents/document/msd%3A123")
        assertNull(UriResolver.folderOf(context, uri))
        val bad = Uri.parse("content://com.android.providers.downloads.documents/document/msd%3Anope")
        assertNull(UriResolver.folderOf(context, bad))
    }
}
