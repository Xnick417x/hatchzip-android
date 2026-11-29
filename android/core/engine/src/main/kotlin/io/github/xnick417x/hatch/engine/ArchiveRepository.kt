package io.github.xnick417x.hatch.engine

import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// How opening an archive ended.
sealed interface OpenResult {
    data class Opened(val session: ArchiveSession) : OpenResult
    data object PasswordNeeded : OpenResult
    data object WrongPassword : OpenResult
    data class Failed(val kind: ErrorKind, val message: String) : OpenResult
}

// Opening and inspecting archives. Nothing here changes anything on disk.
interface ArchiveRepository {
    val info: EngineInfo

    // Opens [path] for looking. [onReading] is called with bytes read and the total while a compressed tar is read in full, which takes a while for a large one.
    suspend fun open(
        path: String,
        password: String? = null,
        onReading: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): OpenResult

    // Where its first volume and journal are.
    suspend fun locate(path: String): Result<Located>

    // What a half-extracted archive's journal says, or null when it isn't half extracted.
    suspend fun progressOf(path: String): JournalRecord?
}

// An open archive. Close it when the screen showing it goes away, and before extracting it.
interface ArchiveSession : AutoCloseable {
    val info: ArchiveInfo

    suspend fun list(dir: String): Result<List<ArchiveEntry>>
    suspend fun search(query: String, limit: Int = 500): Result<List<ArchiveEntry>>

    // How much space extracting into [output] needs.
    suspend fun plan(output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan>

    // Extracts one file from the open archive session to destPath without modifying the archive.
    suspend fun extractEntry(entryPath: String, destPath: String): Result<String> =
        Result.failure(UnsupportedOperationException("single-entry extraction unavailable"))

    // Extracts one folder subtree from the open archive session into destDir.
    suspend fun extractFolder(folderPath: String, destDir: String): Result<Long> =
        Result.failure(UnsupportedOperationException("folder extraction unavailable"))
}

class EngineArchiveRepository(
    private val backend: EngineBackend,
    override val info: EngineInfo,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ArchiveRepository {

    override suspend fun open(
        path: String,
        password: String?,
        onReading: (Long, Long) -> Unit,
    ): OpenResult = coroutineScope {
        val reads = backend.readsNew()
        val poller = launch {
            while (isActive) {
                delay(200)
                val (done, total) = backend.readsGet(reads)
                if (total > 0) onReading(done, total)
            }
        }
        try {
            // The native open can't be interrupted. If the screen went away meanwhile, withContext throws on the way out and the result is lost, so the handle is caught inside and closed here rather than left open.
            var opened: ArchiveInfo? = null
            val result = try {
                withContext(io + NonCancellable) { backend.open(path, password, reads).also { opened = it.getOrNull() } }
            } catch (e: CancellationException) {
                opened?.let { backend.close(it.handle) }
                throw e
            }
            if (!currentCoroutineContext().isActive) {
                opened?.let { backend.close(it.handle) }
                throw CancellationException("the archive screen went away while it opened")
            }
            result.fold(
                onSuccess = { OpenResult.Opened(EngineArchiveSession(backend, it, io)) },
                onFailure = { e ->
                    when ((e as? EngineException)?.kind) {
                        ErrorKind.PASSWORD_NEEDED -> OpenResult.PasswordNeeded
                        ErrorKind.WRONG_PASSWORD -> OpenResult.WrongPassword
                        null -> OpenResult.Failed(ErrorKind.FAILED, e.message ?: "The archive could not be opened.")
                        else -> OpenResult.Failed(e.kind, e.message ?: "The archive could not be opened.")
                    }
                },
            )
        } finally {
            poller.cancel()
            backend.readsFree(reads)
        }
    }

    override suspend fun locate(path: String) = withContext(io) { backend.locate(path) }

    override suspend fun progressOf(path: String): JournalRecord? =
        withContext(io) { backend.progressOf(path).getOrNull() }
}

private class EngineArchiveSession(
    private val backend: EngineBackend,
    override val info: ArchiveInfo,
    private val io: CoroutineDispatcher,
) : ArchiveSession {
    @Volatile private var closed = false

    override suspend fun list(dir: String) = withContext(io) { backend.list(info.handle, dir) }

    override suspend fun search(query: String, limit: Int) =
        withContext(io) { backend.search(info.handle, query, limit) }

    override suspend fun plan(output: String, keepArchive: Boolean, keepFree: Long) =
        withContext(io) { backend.plan(info.handle, output, keepArchive, keepFree) }

    override suspend fun extractEntry(entryPath: String, destPath: String) =
        withContext(io) { backend.extractEntry(info.handle, entryPath, destPath) }

    override suspend fun extractFolder(folderPath: String, destDir: String) =
        withContext(io) { backend.extractFolder(info.handle, folderPath, destDir) }

    override fun close() {
        if (!closed) {
            closed = true
            backend.close(info.handle)
        }
    }
}

// Which file names HatchZip opens as archives.
object Archives {
    private val endings = listOf(
        ".zip", ".7z", ".rar", ".tar",
        ".tar.gz", ".tgz",
        ".tar.bz2", ".tbz2", ".tbz",
        ".tar.xz", ".txz",
        ".tar.zst", ".tzst",
        ".tar.lz4", ".tlz4",
        ".gz", ".bz2", ".xz", ".zst", ".lz4",
    )

    // Formats extracted through the streaming helper rather than hatchzip-core.
    private val extraEndings = listOf(".tar.lz4", ".tlz4", ".lz4")
    private val coreTarEndings = listOf(".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tbz", ".tar.xz", ".txz", ".tar.zst", ".tzst")
    private val singleStreamEndings = listOf(".gz", ".bz2", ".xz", ".zst")

    fun isExtraArchive(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        if (extraEndings.any { lower.endsWith(it) }) return true
        if (coreTarEndings.any { lower.endsWith(it) }) return false
        return singleStreamEndings.any { lower.endsWith(it) }
    }

    // Formats people may open, besides the ones [isArchive] recognises on sight.
    private val openable = listOf(".jar", ".apk", ".xapk", ".apks", ".apkm", ".aab", ".cbz", ".cbr", ".epub", ".exe", ".xpi", ".docx", ".xlsx", ".pptx", ".odt")

    fun isArchive(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return endings.any { lower.endsWith(it) } || isVolume(lower)
    }

    // Also opens as an archive when asked: ZIP based formats and self-extracting archives.
    fun canOpenAsArchive(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return isArchive(lower) || openable.any { lower.endsWith(it) }
    }

    // `game.7z.001`, `game.r00`, `game.part2.rar`: later volumes of a set.
    fun isVolume(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        val ext = lower.substringAfterLast('.', "")
        if (ext.length >= 3 && ext.all(Char::isDigit)) return true
        if (ext.length == 3 && ext[0] == 'r' && ext.drop(1).all(Char::isDigit)) return true
        if (ext.length == 3 && ext[0] == 'z' && ext.drop(1).all(Char::isDigit)) return true
        return false
    }

    // The format name shown to people, from a file name. Null when the name doesn't tell, and for split volumes too: their label has to be translated, so the UI checks [isVolume] itself.
    fun formatOf(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> "TAR.GZ"
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz") -> "TAR.BZ2"
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> "TAR.XZ"
            lower.endsWith(".tar.zst") || lower.endsWith(".tzst") -> "TAR.ZST"
            lower.endsWith(".tar.lz4") || lower.endsWith(".tlz4") -> "TAR.LZ4"
            lower.endsWith(".zip") -> "ZIP"
            lower.endsWith(".7z") -> "7Z"
            lower.endsWith(".rar") -> "RAR"
            lower.endsWith(".tar") -> "TAR"
            lower.endsWith(".gz") -> "GZ"
            lower.endsWith(".bz2") -> "BZ2"
            lower.endsWith(".xz") -> "XZ"
            lower.endsWith(".zst") -> "ZST"
            lower.endsWith(".lz4") -> "LZ4"
            else -> null
        }
    }

    // The journal a half-extracted archive leaves next to its first volume.
    fun journalOf(primary: String) = "$primary.hatchzip"

    // HatchZip's own side files, hidden from listings.
    fun isSideFile(name: String): Boolean =
        name.endsWith(".hatchzip") || name.endsWith(".hatchzip-tail") || name.endsWith(".hatchzip-part")
}
