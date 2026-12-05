package io.github.xnick417x.hatch.feature.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.mimeTypeOf
import java.io.File
import kotlinx.coroutines.flow.first

// How Hatch opens a file in its own viewers from any screen (media viewer or player, text viewer, PDFs via Android); false means the caller decides.
object FileViewers {
    private val media = setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO)

    // A file on the phone, such as a Home bookmark. App packages are left to the browser, which has the installer.
    fun openLocal(context: Context, path: String): Boolean {
        val file = File(path)
        val name = file.name
        val kind = FileKind.of(name, false)
        return when {
            kind in media -> {
                MediaViewerLauncher.open(context, listOf(MediaEntry(path, name, kind, file.length(), file.lastModified())), 0, canDelete = true)
                true
            }
            isHtmlFile(name) || isEditableTextFile(name) -> {
                TextViewerLauncher.open(context, path, htmlPreview = isHtmlFile(name))
                true
            }
            kind == FileKind.APK -> false
            else -> FilesGraph.get(context).opener.open(path)
        }
    }

    // A document in a granted App Storage location, such as a Home bookmark into Termux.
    fun openDocument(context: Context, treeUri: String, documentId: String, name: String): Boolean {
        val uri = runCatching { DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUri), documentId) }.getOrNull() ?: return false
        val kind = FileKind.of(name, false)
        return when {
            kind in media -> {
                MediaViewerLauncher.open(context, listOf(MediaEntry(uri.toString(), name, kind, -1L, 0L)), 0, canDelete = false)
                true
            }
            isHtmlFile(name) || isEditableTextFile(name) -> {
                openDocumentText(context, uri, isHtmlFile(name))
                true
            }
            kind == FileKind.APK -> false
            else -> {
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mimeTypeOf(name))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(view) }.isSuccess
            }
        }
    }

    // Text read and saved through a document link; Hatch holds the folder's grant, so the viewer can write it back.
    fun openDocumentText(context: Context, uri: Uri, html: Boolean) {
        val intent = Intent(context, TextViewerActivity::class.java)
            .setData(uri)
            .putExtra(TextViewerLauncher.EXTRA_HTML, html)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

// "Extract to ./<Archive name>/" from another app: extracts into a folder named after the archive, beside it, in the background; null if the engine can't run.
object QuickExtract {
    // [outputParent] is where the named folder goes; null puts it beside the archive.
    suspend fun start(context: Context, archivePath: String, outputParent: File? = null): String? {
        val engine = io.github.xnick417x.hatch.engine.EngineGraph.get(context)
        if (engine.loadError != null) return null
        val settings = io.github.xnick417x.hatch.data.DataGraph.get(context).settings.settings.first()
        val archive = File(archivePath)
        val target = File(outputParent ?: archive.parentFile, archiveFolderName(archive.name)).path
        if (io.github.xnick417x.hatch.engine.Archives.isExtraArchive(archive.name)) {
            FilesGraph.get(context).operations.enqueue(io.github.xnick417x.hatch.files.FileOperation.ExtractExtra(archivePath, target))
        } else {
            engine.tasks.submit(
                io.github.xnick417x.hatch.engine.TaskRequest.Extract(
                    archive = archivePath,
                    output = target,
                    keepFree = settings.keepFree,
                    verifyFirst = settings.verifyFirst,
                    keepArchive = settings.keepArchive,
                    password = null,
                    here = false,
                ),
                archive.name,
            )
        }
        return target
    }
}

// A file:// path another app handed over: only shared storage, never Hatch's own (or any app's) private folders under /data.
internal fun isSharedStoragePath(path: String?): Boolean {
    if (path.isNullOrEmpty()) return false
    val real = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
    return !real.startsWith("/data/") && real != "/data"
}

// A name another app gave its file, made safe to use as one file name in Hatch's folders.
internal fun safeFileName(name: String?, fallback: String): String {
    val base = name?.substringAfterLast('/')?.substringAfterLast('\\')?.replace("\u0000", "")?.trim().orEmpty()
    return if (base.isEmpty() || base == "." || base == "..") fallback else base
}
