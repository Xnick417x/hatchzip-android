package io.github.xnick417x.hatch.files

import io.github.xnick417x.hatch.engine.Archives
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// Finds archives halfway through an extraction in place. Such an archive is truncated, and its index lives in the progress files beside it, which only work at the archive's own path, so it may not be moved, renamed or copied apart from them.
object HalfExtracted {
    private const val JOURNAL = ".hatchzip"
    private const val TAIL = ".hatchzip-tail"

    // Whether [file] is part of an archive halfway through an extraction: its first volume, with the journal beside it, or any other volume of that set.
    fun isArchive(file: File): Boolean {
        if (!file.isFile) return false
        if (File(Archives.journalOf(file.path)).exists()) return true
        if (!Archives.isVolume(file.name)) return false
        val journals = file.parentFile?.listFiles { f -> f.isFile && f.name.endsWith(JOURNAL) } ?: return false
        return journals.any { j ->
            val primary = j.name.removeSuffix(JOURNAL)
            File(j.parentFile, primary).exists() && inSet(primary, file.name)
        }
    }

    // Whether [file] carries its set's journal, so moving it to the trash takes the journal along.
    fun carriesJournal(file: File): Boolean = File(Archives.journalOf(file.path)).exists()

    // Whether [name] belongs to the archive whose first volume is [primary]: the archive, its progress files, or another volume named the way that format names them. Matching on the naming scheme rather than a shared stem keeps `game.zip` apart from `game.7z.001`.
    fun inSet(primary: String, name: String): Boolean {
        if (name.equals(primary, ignoreCase = true)) return true
        if (name.equals(primary + JOURNAL, ignoreCase = true) || name.equals(primary + TAIL, ignoreCase = true)) return true
        val i = RegexOption.IGNORE_CASE
        fun volumes(stem: String, pattern: String) = Regex("^" + Regex.escape(stem) + pattern + "$", i).matches(name)
        Regex("""^(.+)\.\d{3,}$""").find(primary)?.let { return volumes(it.groupValues[1], """\.\d{3,}""") }
        Regex("""^(.+)\.part\d+\.rar$""", i).find(primary)?.let { return volumes(it.groupValues[1], """\.part\d+\.rar""") }
        Regex("""^(.+)\.rar$""", i).find(primary)?.let { return volumes(it.groupValues[1], """\.r\d\d""") }
        Regex("""^(.+)\.zip$""", i).find(primary)?.let { return volumes(it.groupValues[1], """\.z\d\d""") }
        return false
    }

    // Whether a journal that still matters is anywhere inside [dir]. Looks at up to [limit] entries, and answers yes when it can't finish, which errs on the side of refusing.
    fun within(dir: File, limit: Int = 50_000): Boolean {
        var seen = 0
        val queue = ArrayDeque<File>()
        queue.add(dir)
        while (queue.isNotEmpty()) {
            val children = queue.removeFirst().listFiles() ?: continue
            for (c in children) {
                if (++seen > limit) return true
                if (c.isFile && c.name.endsWith(JOURNAL) && matters(c)) return true
                if (c.isDirectory && !Files.isSymbolicLink(c.toPath())) queue.add(c)
            }
        }
        return false
    }

    // A journal matters while its archive is there, and also when the archive is gone but the run is not finished: the saved tail is then the only way back to the rest, if the archive is put back. Only a finished run's leftovers guard nothing.
    private fun matters(journal: File): Boolean {
        if (File(journal.parentFile, journal.name.removeSuffix(JOURNAL)).exists()) return true
        val record = runCatching { Json.parseToJsonElement(journal.readText()).jsonObject }.getOrNull() ?: return true
        val done = record["done"]?.jsonPrimitive?.booleanOrNull ?: false
        val committed = record["committed_len"]?.jsonPrimitive?.longOrNull
        return !(done || committed == 0L)
    }
}
