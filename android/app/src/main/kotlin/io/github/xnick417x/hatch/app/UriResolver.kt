package io.github.xnick417x.hatch.app

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import io.github.xnick417x.hatch.files.LocalOperationsRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Turns what another app hands over into a path on disk. In-place extraction shrinks the archive file itself, so a real path is needed; when the sender only gives a stream (a mail attachment, a cloud file), the archive is copied into Downloads and that copy is opened.
object UriResolver {
    sealed interface Resolved {
        data class Path(val path: String) : Resolved
        data class Copied(val path: String) : Resolved
        data class Failed(val reason: String) : Resolved
    }

    suspend fun resolve(context: Context, uri: Uri, copyIfNeeded: Boolean = true): Resolved = withContext(Dispatchers.IO) {
        // A file link into private app folders (Hatch's own included) is neither opened nor copied out.
        if (uri.scheme == ContentResolver.SCHEME_FILE && !isSharedPath(uri.path)) return@withContext Resolved.Failed("private")
        pathOf(context, uri)?.takeIf { isSharedPath(it) }?.let { p ->
            val f = File(p)
            if (f.isFile && f.canRead()) return@withContext Resolved.Path(f.path)
        }
        if (!copyIfNeeded) return@withContext Resolved.Failed("no path")
        copyToDownloads(context, uri)
    }

    // For extracting in place from another app's request: the real file only when one of Android's own storage providers hands it over and the sender really granted it; anything else is copied first, so the original is never consumed.
    suspend fun resolveForExtract(context: Context, uri: Uri): Resolved = withContext(Dispatchers.IO) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return@withContext Resolved.Failed("not a link")
        val system = uri.authority == EXTERNAL_STORAGE || uri.authority == DOWNLOADS
        val granted = system && runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
        if (granted) {
            pathOf(context, uri)?.takeIf { isSharedPath(it) }?.let { p ->
                val f = File(p)
                if (f.isFile && f.canRead()) return@withContext Resolved.Path(f.path)
            }
        }
        // A private copy in the cache, extracted into Download and removed afterwards, so only the extracted folder shows.
        copyTo(context, uri, File(context.cacheDir, "$QUICK_EXTRACT_DIR/${java.util.UUID.randomUUID()}"))
    }

    // Internal storage under its real name: /sdcard and its other aliases are links, and Hatch only knows storage by the name Android gives it.
    fun storagePath(path: String): String {
        val root = Environment.getExternalStorageDirectory().path
        val alias = STORAGE_ALIASES.firstOrNull { path == it || path.startsWith("$it/") } ?: return path
        return root + path.removePrefix(alias)
    }

    private val STORAGE_ALIASES = listOf("/sdcard", "/mnt/sdcard", "/storage/self/primary", "/mnt/user/0/primary")

    // Shared storage, never a private app folder under /data.
    fun isSharedPath(path: String?): Boolean {
        if (path.isNullOrEmpty()) return false
        val real = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
        return real != "/data" && !real.startsWith("/data/")
    }

    // The path behind [uri] when one can be found without copying.
    fun pathOf(context: Context, uri: Uri): String? {
        when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> return uri.path?.let(::storagePath)
            ContentResolver.SCHEME_CONTENT -> Unit
            else -> return null
        }
        val authority = uri.authority ?: return null
        if (DocumentsContract.isDocumentUri(context, uri)) {
            val docId = DocumentsContract.getDocumentId(uri)
            when (authority) {
                EXTERNAL_STORAGE -> return externalDocumentPath(docId, Environment.getExternalStorageDirectory().path)
                DOWNLOADS -> {
                    if (docId.startsWith("raw:")) return docId.removePrefix("raw:")
                    downloadsByName(context, uri)?.let { return it }
                }
                MEDIA_DOCUMENTS -> {
                    val (type, id) = docId.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    val base = when (type) {
                        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else -> MediaStore.Files.getContentUri("external")
                    }
                    return dataColumn(context, Uri.withAppendedPath(base, id))
                }
            }
        }
        if (authority == "media" || authority.startsWith("media")) return dataColumn(context, uri)
        // Some file managers send their own FileProvider URIs whose last segments are the path.
        uri.path?.let { p ->
            val candidates = listOf(p, p.substringAfter("/root"), p.substringAfter("/external_files").let { "${Environment.getExternalStorageDirectory().path}$it" })
            candidates.firstOrNull { it.startsWith("/storage/") && File(it).isFile }?.let { return it }
        }
        return dataColumn(context, uri)
    }

    // The folder behind [uri] when it names one, as when another app asks to show a folder. The system's storage provider names folders as documents, trees or roots; other apps send file URIs or their own providers, which only help when they reveal a path.
    fun folderOf(context: Context, uri: Uri): String? {
        val path = when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> uri.path?.let(::storagePath)
            ContentResolver.SCHEME_CONTENT -> when (uri.authority) {
                EXTERNAL_STORAGE -> documentIdOf(uri.pathSegments)?.let {
                    externalDocumentPath(it, Environment.getExternalStorageDirectory().path)
                }
                DOWNLOADS -> documentIdOf(uri.pathSegments)?.let { id ->
                    when {
                        // `document/downloads` or `root/downloads`, the whole Downloads folder.
                        id.removeSuffix(":") == "downloads" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
                        id.startsWith("raw:") -> id.removePrefix("raw:")
                        // Folders inside Download, named by their MediaStore row.
                        id.startsWith("msd:") || id.startsWith("msf:") -> id.substringAfter(':').toLongOrNull()?.let {
                            dataColumn(context, MediaStore.Files.getContentUri("external", it))
                        }
                        else -> null
                    }
                }
                else -> uri.path?.let { p ->
                    listOf(p, p.substringAfter("/root"), Environment.getExternalStorageDirectory().path + p.substringAfter("/external_files"))
                        .firstOrNull { it.startsWith("/storage/") && File(it).isDirectory }
                } ?: runCatching { pathOf(context, uri) }.getOrNull()
            }
            else -> null
        } ?: return null
        val dir = File(path).normalize()
        if (!dir.isDirectory) return null
        // A file URI can name any folder; HatchZip's own private files are not for browsing.
        val own = runCatching { File(context.applicationInfo.dataDir).canonicalFile }.getOrNull()
        val real = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        if (own != null && generateSequence(real) { it.parentFile }.any { it == own }) return null
        return dir.path
    }

    // The document a storage provider URI points at, from its decoded path segments: `document/ID`, `tree/ID`, `tree/ID/document/ID`, or `root/ID` for a whole volume, which the external storage provider names `ID:`.
    fun documentIdOf(segments: List<String>): String? = when {
        segments.size >= 4 && segments[0] == "tree" && segments[2] == "document" -> segments[3]
        segments.size >= 2 && (segments[0] == "document" || segments[0] == "tree") -> segments[1]
        segments.size >= 2 && segments[0] == "root" -> segments[1] + ":"
        else -> null
    }.takeIf { !it.isNullOrEmpty() }

    // MIME types other apps use when they ask to show a folder.
    val FOLDER_TYPES = setOf(
        DocumentsContract.Document.MIME_TYPE_DIR,
        "vnd.android.document/root",
        "resource/folder",
        "inode/directory",
        "x-directory/normal",
    )

    // "primary:Download/game.zip" and "1A2B-3C4D:game.zip" from the system's storage provider.
    fun externalDocumentPath(docId: String, primaryRoot: String): String? {
        val colon = docId.indexOf(':')
        if (colon < 0) return null
        val volume = docId.substring(0, colon)
        val rest = docId.substring(colon + 1)
        val root = if (volume.equals("primary", ignoreCase = true)) primaryRoot else "/storage/$volume"
        return if (rest.isEmpty()) root else "$root/$rest"
    }

    @Suppress("DEPRECATION")
    private fun dataColumn(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.stringAt(MediaStore.MediaColumns.DATA) else null
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    // The Downloads provider hides paths; the same name and size in Downloads is the same file.
    private fun downloadsByName(context: Context, uri: Uri): String? {
        val (name, size) = nameAndSize(context, uri) ?: return null
        val f = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name)
        return f.path.takeIf { f.isFile && (size == null || f.length() == size) }
    }

    private fun nameAndSize(context: Context, uri: Uri): Pair<String, Long?>? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.stringAt(OpenableColumns.DISPLAY_NAME) ?: return@use null
            val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
            name to (if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else null)
        }
    }.getOrNull()

    private fun copyToDownloads(context: Context, uri: Uri): Resolved =
        copyTo(context, uri, File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Hatch"))

    private val copyLock = Any()

    private fun copyTo(context: Context, uri: Uri, dir: File): Resolved {
        val name = nameAndSize(context, uri)?.first?.let(::safeName) ?: "archive"
        if (!dir.isDirectory && !dir.mkdirs()) return Resolved.Failed("${dir.name} could not be created")
        // Its own temp file, and the name is picked and taken in one step: two files with the same name arriving at once can't mix.
        val tmp = File(dir, ".${name}.${java.util.UUID.randomUUID()}.hatch-copy")
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return Resolved.Failed("the sending app gave nothing to read")
            input.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out, 1 shl 20) } }
            val target = synchronized(copyLock) {
                val wanted = File(dir, name)
                val free = if (wanted.exists()) LocalOperationsRepository.uniqueName(wanted) else wanted
                if (tmp.renameTo(free)) free else null
            } ?: return Resolved.Failed("the copy could not be named $name")
            Resolved.Copied(target.path)
        } catch (e: Exception) {
            Resolved.Failed(e.message ?: e.toString())
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    // A display name sent by another app may hold anything, including a path.
    fun safeName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.map { if (it in "\\:*?\"<>|" || it.code < 32) '_' else it }.joinToString("")
        return cleaned.trimStart('.').ifEmpty { "archive" }.take(200)
    }

    private fun Cursor.stringAt(column: String): String? {
        val i = getColumnIndex(column)
        return if (i >= 0 && !isNull(i)) getString(i) else null
    }

    // Under the cache: archives copied for a one-tap extract, removed once extracted.
    const val QUICK_EXTRACT_DIR = "quick_extract"
    private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
    private const val DOWNLOADS = "com.android.providers.downloads.documents"
    private const val MEDIA_DOCUMENTS = "com.android.providers.media.documents"
}
