package io.github.xnick417x.hatch.engine

import android.content.Context
import java.io.File

// The engine's objects, made once per process. The app builds it in `Application.onCreate`; the service reaches it through [get].
class EngineGraph private constructor(context: Context, backend: EngineBackend?) {
    private val app = context.applicationContext

    // Why the native engine could not be loaded, when it couldn't.
    val loadError: Throwable?

    val backend: EngineBackend
    val info: EngineInfo

    init {
        var error: Throwable? = null
        // Loading the library happens on first use of NativeBridge, inside init().
        val chosen = backend ?: NativeEngineBackend()
        val started = runCatching { chosen.init(File(app.filesDir, "engine").path).getOrThrow() }
            .onFailure { error = it }
            .let { r -> if (r.isSuccess) r else Result.failure(r.exceptionOrNull()!!) }
        loadError = error
        // UnsatisfiedLinkError and friends are Errors, not Exceptions; runCatching catches both.
        this.backend = if (started.isSuccess) chosen else UnavailableBackend(error)
        info = started.getOrNull() ?: EngineInfo(version = "unavailable", rar = false)
    }

    val archives: ArchiveRepository = EngineArchiveRepository(this.backend, info)

    val tasks: TaskRepository = EngineTaskRepository(
        backend = this.backend,
        stateFile = File(app.filesDir, "engine/tasks.json"),
        onActive = { active -> if (active) ExtractionService.start(app) },
    )

    val notifier: TaskNotifier = TaskNotifier(app, tasks)

    companion object {
        @Volatile private var instance: EngineGraph? = null

        fun get(context: Context): EngineGraph =
            instance ?: synchronized(this) {
                instance ?: EngineGraph(context, null).also { instance = it }
            }

        // For tests: an engine on a fake backend.
        fun install(context: Context, backend: EngineBackend): EngineGraph =
            synchronized(this) { EngineGraph(context, backend).also { instance = it } }
    }
}

// Stands in when the native library failed to load, so the app can say so instead of crashing.
private class UnavailableBackend(private val cause: Throwable?) : EngineBackend {
    private fun <T> fail(): Result<T> = Result.failure(
        // Only the raw cause: each screen wraps it in its own translated "engine unavailable" text, so English here would show up mid-sentence.
        EngineException(ErrorKind.FAILED, cause?.message ?: "unavailable"),
    )

    override fun init(stateDir: String): Result<EngineInfo> = fail()
    override fun locate(path: String): Result<Located> = fail()
    override fun progressOf(path: String): Result<JournalRecord?> = Result.success(null)
    override fun readsNew() = 0L
    override fun readsGet(id: Long) = 0L to 0L
    override fun readsFree(id: Long) = Unit
    override fun open(path: String, password: String?, reads: Long): Result<ArchiveInfo> = fail()
    override fun list(handle: Long, dir: String): Result<List<ArchiveEntry>> = fail()
    override fun search(handle: Long, query: String, limit: Int): Result<List<ArchiveEntry>> = fail()
    override fun close(handle: Long) = Unit
    override fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan> = fail()
    override fun start(request: TaskRequest, listener: NativeListener): Result<Long> = fail()
    override fun progress(id: Long) = LongArray(6)
    override fun stop(id: Long) = Unit
    override fun free(id: Long) = Unit
}
