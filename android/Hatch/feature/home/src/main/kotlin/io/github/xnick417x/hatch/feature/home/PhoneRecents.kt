package io.github.xnick417x.hatch.feature.home

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import io.github.xnick417x.hatch.data.RecentsFilter
import io.github.xnick417x.hatch.files.StorageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.File

// A new file on the phone: when Android first listed it.
data class PhoneFile(val path: String, val addedAt: Long)

// Newest files in the phone's own folders, again whenever they change.
object PhoneRecents {
    fun files(context: Context, filter: RecentsFilter): Flow<List<PhoneFile>> = callbackFlow {
        val resolver = context.applicationContext.contentResolver
        val changes = Channel<Unit>(Channel.CONFLATED)
        changes.trySend(Unit)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                changes.trySend(Unit)
            }
        }
        resolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, observer)
        launch {
            while (true) {
                changes.receive()
                send(runCatching { query(resolver, filter) }.getOrDefault(emptyList()))
                // A burst of changes, such as a scan, is read once a second.
                delay(1_000)
            }
        }
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.flowOn(Dispatchers.IO)

    private fun query(resolver: ContentResolver, filter: RecentsFilter): List<PhoneFile> {
        if (!StorageAccess.hasAllFilesAccess()) return emptyList()
        val (where, values) = selection(filter)
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, values.toTypedArray())
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_ADDED))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(ContentResolver.QUERY_ARG_LIMIT, SCANNED)
        }
        val projection = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DATE_ADDED)
        val found = ArrayList<PhoneFile>()
        resolver.query(MediaStore.Files.getContentUri("external"), projection, args, null)?.use { c ->
            while (c.moveToNext() && found.size < KEPT) {
                val path = c.getString(0) ?: continue
                if (!worthShowing(path) || path in filter.removed || !File(path).isFile) continue
                found += PhoneFile(path, c.getLong(1) * 1000)
            }
        }
        return found
    }

    // Leaves out what was cleared and what Hatch extracted, before the limit.
    internal fun selection(filter: RecentsFilter): Pair<String, List<String>> {
        val data = MediaStore.MediaColumns.DATA
        val added = MediaStore.MediaColumns.DATE_ADDED
        val where = StringBuilder(
            "(${MediaStore.MediaColumns.IS_DOWNLOAD} = 1 OR " + FOLDERS.joinToString(" OR ") { "$data LIKE '%/$it/%'" } + ")" +
                " AND ${MediaStore.MediaColumns.SIZE} > 0 AND $added > ?",
        )
        val values = mutableListOf((filter.clearedAt / 1000).toString())
        filter.extractions.forEach { span ->
            where.append(" AND NOT (($data = ? OR $data LIKE ? ESCAPE '\\') AND $added BETWEEN ? AND ?)")
            values += span.path
            values += likePrefix(span.path.trimEnd('/') + "/")
            values += (span.from / 1000 - 1).toString()
            values += (span.to / 1000).toString()
        }
        return where.toString() to values
    }

    private fun likePrefix(prefix: String): String =
        prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    // Hidden and app-private places, and Hatch's own work files, stay out.
    internal fun worthShowing(path: String): Boolean =
        !path.contains("/.") && !path.contains("/Android/data/") && !path.contains("/Android/obb/")

    // Android's standard folders; anything inside them counts too.
    private val FOLDERS = listOf(
        "Download", "DCIM", "Pictures", "Movies", "Music", "Documents",
        "Recordings", "Audiobooks", "Podcasts", "Ringtones", "Alarms", "Notifications",
    )
    private const val SCANNED = 400
    private const val KEPT = 60
}
