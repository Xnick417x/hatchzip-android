package io.github.xnick417x.hatch.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// Server photo previews: EXIF thumb or a shrunk image, two at a time.
object RemoteThumbnails {
    private const val HEAD_BYTES = 128 * 1024
    private const val MAX_FULL_BYTES = 30L * 1024 * 1024
    private const val EDGE_PX = 320
    private val gate = Semaphore(2)

    // The preview made earlier, if any; reads nothing from the server.
    fun cached(server: NetworkServer, item: RemoteFileItem, cacheDir: File): File? {
        if (item.isDirectory || item.kind != FileKind.IMAGE) return null
        return File(File(cacheDir, "remote_thumbs"), keyOf(server, item) + ".jpg").takeIf { it.isFile && it.length() > 0 }
    }

    suspend fun thumbnailFor(network: NetworkRepository, server: NetworkServer, item: RemoteFileItem, cacheDir: File): File? {
        if (item.isDirectory || item.kind != FileKind.IMAGE) return null
        val dir = File(cacheDir, "remote_thumbs").apply { mkdirs() }
        val out = File(dir, keyOf(server, item) + ".jpg")
        if (out.isFile && out.length() > 0) return out
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                if (out.isFile && out.length() > 0) return@withContext out
                runCatching { make(network, server, item, dir, out) }.getOrNull()
            }
        }
    }

    private fun make(network: NetworkRepository, server: NetworkServer, item: RemoteFileItem, dir: File, out: File): File? {
        if (isJpeg(item.name)) {
            val head = network.readHead(server, item.path, HEAD_BYTES)
            val exif = runCatching { ExifInterface(ByteArrayInputStream(head)) }.getOrNull()
            val preview = exif?.thumbnailBytes
            if (preview != null) {
                val bmp = BitmapFactory.decodeByteArray(preview, 0, preview.size)
                if (bmp != null) return save(rotate(bmp, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)), out)
            }
        }
        if (item.size > MAX_FULL_BYTES) return null
        // Unique, so two loads of one picture can't share a file.
        val temp = File(dir, "download-${java.util.UUID.randomUUID()}")
        try {
            // Capped while reading, since a server can list a file smaller than it is.
            val bytes = network.readHead(server, item.path, (MAX_FULL_BYTES + 1).toInt())
            if (bytes.size > MAX_FULL_BYTES) return null
            temp.writeBytes(bytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temp.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= EDGE_PX && bounds.outHeight / (sample * 2) >= EDGE_PX) sample *= 2
            val bmp = BitmapFactory.decodeFile(temp.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val orientation = runCatching { ExifInterface(temp.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
            return save(rotate(bmp, orientation), out)
        } finally {
            temp.delete()
        }
    }

    private fun save(bmp: Bitmap, out: File): File {
        val scale = EDGE_PX.toFloat() / maxOf(bmp.width, bmp.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        val temp = File(out.parentFile, "${out.name}.${java.util.UUID.randomUUID()}.part")
        try {
            val written = temp.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (!written || !temp.renameTo(out)) throw java.io.IOException("preview not saved")
        } finally {
            if (temp.exists()) temp.delete()
        }
        return out
    }

    private fun rotate(bmp: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
    }

    private fun isJpeg(name: String) = name.lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") }

    // A changed photo (new size or date) gets a new preview.
    private fun keyOf(server: NetworkServer, item: RemoteFileItem): String {
        val raw = "${server.id}|${item.path}|${item.size}|${item.lastModified}"
        return MessageDigest.getInstance("SHA-1").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
