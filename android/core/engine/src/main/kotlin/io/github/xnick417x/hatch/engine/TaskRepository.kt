package io.github.xnick417x.hatch.engine

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

enum class TaskKind { EXTRACT, TEST, RESTORE }

enum class TaskPhase {
    QUEUED,
    CHECKING,
    VERIFYING,
    WORKING,

    // Stop asked for; the run stops at its next safe point.
    PAUSING,
    PAUSED,
    EXTRACTED,
    TESTED,
    RESTORED,
    NO_SPACE,
    FAILED,
    CANCELLED,
    ;

    val isActive: Boolean
        get() = this == QUEUED || this == CHECKING || this == VERIFYING || this == WORKING || this == PAUSING

    val isRunning: Boolean
        get() = this == CHECKING || this == VERIFYING || this == WORKING || this == PAUSING

    val isSuccess: Boolean
        get() = this == EXTRACTED || this == TESTED || this == RESTORED
}

data class TaskState(
    val id: Long,
    val kind: TaskKind,
    val request: TaskRequest,
    // The archive's file name, as shown.
    val name: String,
    val phase: TaskPhase = TaskPhase.QUEUED,
    // Where the files go, once the engine has said.
    val output: String? = null,
    val keepArchive: Boolean = false,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    // What is left of the archive on disk while it is extracted in place.
    val archiveLeft: Long = 0,
    // The largest solid block still to do: its space and progress are only kept once all of it is out.
    val solidBlock: Long = 0,
    val readDone: Long = 0,
    val readTotal: Long = 0,
    // Bytes per second, smoothed.
    val speed: Long = 0,
    val etaSeconds: Long? = null,
    val plan: SpacePlan? = null,
    val message: String? = null,
    // A journal exists, so running it again continues instead of starting over.
    val resumable: Boolean = false,
    val entries: Long? = null,
    val setAside: Long = 0,
    // For a restore: the archive was never changed, only the progress discarded.
    val kept: Boolean = false,
    // Found after the app was closed or killed mid-run.
    val interrupted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
) {
    val fraction: Float?
        get() = when {
            phase == TaskPhase.CHECKING && readTotal > 0 -> (readDone.toFloat() / readTotal).coerceIn(0f, 1f)
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            else -> null
        }

    // It can be run again and continue: paused, interrupted, out of space, or failed with progress kept.
    val canResume: Boolean
        get() = phase == TaskPhase.PAUSED || phase == TaskPhase.NO_SPACE ||
            (phase == TaskPhase.FAILED && (resumable || kind != TaskKind.RESTORE))

    // Half extracted: the archive can be turned back into a normal one.
    val canRestore: Boolean
        get() = kind == TaskKind.EXTRACT && resumable && !phase.isActive
}

sealed interface TaskPrompt {
    val taskId: Long
    val name: String

    data class Password(override val taskId: Long, override val name: String, val wrong: Boolean) : TaskPrompt

    data class Replace(
        override val taskId: Long,
        override val name: String,
        val question: ReplaceQuestion,
    ) : TaskPrompt
}

// A task that ended, for notifications and messages.
data class TaskEvent(val task: TaskState)

// Extractions, tests and restores, run concurrently when their paths do not overlap.
interface TaskRepository {
    val tasks: StateFlow<List<TaskState>>

    // A question the running task waits on.
    val prompt: StateFlow<TaskPrompt?>
    val finished: SharedFlow<TaskEvent>

    // Queues a request and returns its id. An archive already queued or running returns that task.
    fun submit(request: TaskRequest, name: String): Long

    // Stops a running task at its next safe point, or takes a queued one off the queue.
    fun pause(id: Long)

    // Runs a paused, interrupted or failed task again; it continues from its journal.
    fun resume(id: Long)

    // Turns the task's half-extracted archive back into a normal one.
    fun restore(id: Long): Long?
    fun dismiss(id: Long)
    fun clearFinished()
    fun answerPassword(taskId: Long, password: String?)
    fun answerReplace(taskId: Long, answer: ReplaceAnswer?)

    // Pauses everything, as when the system ends the foreground service.
    fun pauseAll()

    // The task for [archive], if any. Notifications name tasks by archive, since ids are handed out again after the process restarts.
    fun idOf(archive: String, fallback: Long = -1): Long? {
        val list = tasks.value
        // The id in the notification still names the right task while the process lives.
        list.firstOrNull { it.id == fallback && it.request.archive == archive }?.let { return it.id }
        return list.lastOrNull { it.request.archive == archive && it.kind == TaskKind.EXTRACT }?.id
    }

    // Returns once the extractions saved by an earlier run are back in [tasks].
    suspend fun awaitRestored() = Unit
}

// Kept between runs: the extractions that were not finished, without passwords.
@Serializable
private data class SavedTask(
    val request: TaskRequest,
    val name: String,
    val output: String? = null,
    val keepArchive: Boolean = false,
)

class EngineTaskRepository(
    private val backend: EngineBackend,
    private val stateFile: File?,
    private val onActive: (Boolean) -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val maxConcurrent: Int = MAX_CONCURRENT_TASKS,
) : TaskRepository {
    // Whether a copy, move or delete is working on a path. An extraction never starts on an archive or into a folder that one is changing. Set by the app.
    @Volatile var fileBusy: (TaskState) -> Boolean = { false }

    private val restored = CompletableDeferred<Unit>()

    // Asks for the state file to be written; declared before init, which starts its writer.
    private val saves = Channel<Unit>(Channel.CONFLATED)

    override suspend fun awaitRestored() = restored.await()
    private val ids = AtomicLong(1)
    private val _tasks = MutableStateFlow<List<TaskState>>(emptyList())
    override val tasks: StateFlow<List<TaskState>> = _tasks.asStateFlow()
    private val _prompt = MutableStateFlow<TaskPrompt?>(null)
    override val prompt: StateFlow<TaskPrompt?> = _prompt.asStateFlow()
    private val _finished = MutableSharedFlow<TaskEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val finished: SharedFlow<TaskEvent> = _finished.asSharedFlow()

    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val promptLock = Mutex()

    // Active runs keyed by task id, each with its own native handle and prompt waiters.
    private val running = mutableMapOf<Long, Running>()

    // [task] stays known while the engine winds down, even if the card was already dismissed.
    private class Running(val taskId: Long, @Volatile var task: TaskState) {
        @Volatile var nativeId: Long = -1
        @Volatile var passwordAnswer: CompletableDeferred<String?>? = null
        @Volatile var replaceAnswer: CompletableDeferred<ReplaceAnswer?>? = null
        @Volatile var stopRequested = false
        @Volatile var sawTerminal = false
        val done = CompletableDeferred<Unit>()
    }

    init {
        scope.launch {
            try {
                restoreSaved()
            } finally {
                restored.complete(Unit)
            }
            save()
        }
        scope.launch { writer() }
        scope.launch { loop() }
    }

    private fun update(id: Long, f: (TaskState) -> TaskState) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    private fun find(id: Long) = _tasks.value.firstOrNull { it.id == id }

    override fun submit(request: TaskRequest, name: String): Long {
        synchronized(lock) {
            _tasks.value.firstOrNull { it.request.archive == request.archive && it.phase.isActive }?.let { return it.id }
            val id = ids.getAndIncrement()
            val kind = when (request) {
                is TaskRequest.Extract -> TaskKind.EXTRACT
                is TaskRequest.Test -> TaskKind.TEST
                is TaskRequest.Restore -> TaskKind.RESTORE
            }
            val keep = (request as? TaskRequest.Extract)?.keepArchive ?: false
            // Only a run that stopped halfway hands on where it was going; a finished or failed one says nothing about the next.
            val previous = _tasks.value.lastOrNull {
                it.request.archive == request.archive && it.kind == kind && it.resumable &&
                    (it.phase == TaskPhase.PAUSED || it.phase == TaskPhase.NO_SPACE || it.phase == TaskPhase.FAILED)
            }
            // Known before the engine says so, so nothing moves the folder in the meantime.
            val output = (request as? TaskRequest.Extract)?.output ?: previous?.output
            // A finished or paused entry for the same archive and kind is replaced, so the list shows one row per archive.
            _tasks.update { list ->
                list.filterNot { it.request.archive == request.archive && it.kind == kind && !it.phase.isActive } +
                    TaskState(
                        id = id,
                        kind = kind,
                        request = request,
                        name = name,
                        keepArchive = keep,
                        output = output,
                        resumable = previous?.resumable ?: false,
                    )
            }
            save()
            kick.trySend(Unit)
            onActive(true)
            return id
        }
    }

    override fun pause(id: Long): Unit = synchronized(lock) {
        val task = find(id) ?: return
        when {
            task.phase == TaskPhase.QUEUED -> {
                // A queued continuation stays one: its journal is still there.
                val halfway = task.kind == TaskKind.EXTRACT &&
                    (task.resumable || File(Archives.journalOf(task.request.archive)).exists())
                update(id) { it.copy(phase = if (halfway) TaskPhase.PAUSED else TaskPhase.CANCELLED, resumable = halfway, finishedAt = now()) }
                save()
                notifyIdle()
            }
            task.phase.isRunning -> {
                val r = running[id] ?: return
                r.stopRequested = true
                update(id) { it.copy(phase = TaskPhase.PAUSING) }
                if (r.nativeId >= 0) backend.stop(r.nativeId)
                // A question waiting for an answer is answered with "gave up".
                r.passwordAnswer?.complete(null)
                r.replaceAnswer?.complete(null)
                _prompt.update { current -> if (current?.taskId == id) null else current }
            }
        }
    }

    override fun pauseAll() {
        _tasks.value.filter { it.phase.isActive }.forEach { pause(it.id) }
    }

    override fun resume(id: Long) {
        val task = find(id) ?: return
        if (task.phase.isActive) return
        val request = when (val r = task.request) {
            // The journal says where it goes; naming the same folder again is what a resume that is not trusted yet needs.
            is TaskRequest.Extract -> r.copy(output = task.output ?: r.output, here = if (task.output != null) false else r.here)
            else -> r
        }
        submit(request, task.name)
    }

    override fun restore(id: Long): Long? {
        val task = find(id) ?: return null
        if (task.phase.isActive) return null
        return submit(TaskRequest.Restore(task.request.archive), task.name)
    }

    override fun dismiss(id: Long) {
        val task = find(id) ?: return
        if (task.phase.isActive) return
        _tasks.update { list -> list.filterNot { it.id == id } }
        save()
    }

    override fun clearFinished() {
        _tasks.update { list -> list.filter { it.phase.isActive || it.canResume && it.resumable } }
        save()
    }

    override fun answerPassword(taskId: Long, password: String?) {
        val r = synchronized(lock) { running[taskId] } ?: return
        _prompt.update { current -> if (current?.taskId == taskId) null else current }
        r.passwordAnswer?.complete(password)
    }

    override fun answerReplace(taskId: Long, answer: ReplaceAnswer?) {
        val r = synchronized(lock) { running[taskId] } ?: return
        _prompt.update { current -> if (current?.taskId == taskId) null else current }
        r.replaceAnswer?.complete(answer)
    }

    private suspend fun loop() {
        while (scope.isActive) {
            // Picked and marked running in one step, so a pause or cancel can't fall between.
            val batch = synchronized(lock) {
                buildList {
                    while (running.size < maxConcurrent) {
                        // Until the engine has really ended, its archive stays busy: a paused card dismissed and continued at once must wait.
                        val activeTasks = running.values.map { find(it.taskId) ?: it.task }
                        val next = _tasks.value.firstOrNull { candidate ->
                            candidate.phase == TaskPhase.QUEUED && activeTasks.none { conflictsWith(candidate, it) }
                        } ?: break
                        val r = Running(next.id, next)
                        running[next.id] = r
                        update(next.id) { it.copy(phase = TaskPhase.CHECKING, startedAt = now(), message = null, interrupted = false, speed = 0, etaSeconds = null) }
                        add(next to r)
                    }
                }
            }
            if (batch.isNotEmpty()) {
                onActive(true)
                for ((task, r) in batch) {
                    scope.launch { run(task, r) }
                }
            } else {
                notifyIdle()
            }
            kick.receive()
        }
    }

    private fun conflictsWith(candidate: TaskState, active: TaskState): Boolean {
        if (samePath(candidate.request.archive, active.request.archive)) return true
        val outA = dedicatedOutput(candidate)
        val outB = dedicatedOutput(active)
        if (outA != null && outB != null && (withinPath(outA, outB) || withinPath(outB, outA))) return true
        if (outA != null && withinPath(active.request.archive, outA)) return true
        if (outB != null && withinPath(candidate.request.archive, outB)) return true
        return false
    }

    private fun dedicatedOutput(task: TaskState): String? = when (val req = task.request) {
        is TaskRequest.Extract -> {
            val out = task.output ?: req.output
            val parent = File(req.archive).parent
            when {
                out != null && (parent == null || !samePath(out, parent)) -> out
                req.writes != null -> req.writes
                else -> null
            }
        }
        is TaskRequest.Restore -> {
            val out = task.output
            val parent = File(req.archive).parent
            if (out != null && (parent == null || !samePath(out, parent))) out else null
        }
        is TaskRequest.Test -> null
    }

    private fun notifyIdle() {
        if (_tasks.value.none { it.phase.isActive }) onActive(false)
    }

    private suspend fun run(task: TaskState, r: Running) {
        try {
            if (fileBusy(find(task.id) ?: task)) {
                update(task.id) {
                    it.copy(
                        phase = TaskPhase.FAILED,
                        message = "A copy, move or delete is working on this archive or its folder. Run it again once that is done.",
                        finishedAt = now(),
                    )
                }
                return
            }
            val listener = Listener(r)
            val started = withContext(Dispatchers.IO) { backend.start(find(task.id)?.request ?: task.request, listener) }
            started.onFailure { e ->
                update(task.id) { it.copy(phase = TaskPhase.FAILED, message = e.message, finishedAt = now()) }
                return
            }
            r.nativeId = started.getOrThrow()
            // A pause asked for before the engine had an id.
            if (r.stopRequested) backend.stop(r.nativeId)
            val poller = scope.launch { poll(r) }
            r.done.await()
            poller.cancelAndJoin()
            sample(r, final = true)
            backend.free(r.nativeId)
            _prompt.update { current -> if (current?.taskId == task.id) null else current }
            if (!r.sawTerminal) {
                update(task.id) {
                    if (r.stopRequested) {
                        it.copy(phase = TaskPhase.PAUSED, finishedAt = now())
                    } else {
                        it.copy(phase = TaskPhase.FAILED, message = "The task stopped without saying why. Run it again to continue.", finishedAt = now())
                    }
                }
            }
        } finally {
            synchronized(lock) { running.remove(task.id) }
            _prompt.update { current -> if (current?.taskId == task.id) null else current }
            finish(task.id)
            kick.trySend(Unit)
            notifyIdle()
        }
    }

    private suspend fun finish(id: Long) {
        val task = find(id)
        if (task != null) {
            if (task.kind == TaskKind.EXTRACT && !task.phase.isSuccess) {
                // Whether a journal is left decides between "continue" and "start over".
                val record = withContext(Dispatchers.IO) { backend.progressOf(task.request.archive).getOrNull() }
                update(id) { it.copy(resumable = record != null, output = it.output ?: record?.output) }
            }
            _finished.tryEmit(TaskEvent(find(id) ?: task))
        }
        save()
    }

    private suspend fun poll(r: Running) {
        var last = System.nanoTime()
        var lastDone = -1L
        while (scope.isActive) {
            delay(250)
            val now = System.nanoTime()
            sample(r, final = false, elapsedNanos = now - last, lastDone = lastDone)?.let { lastDone = it }
            last = now
        }
    }

    // Reads the counters; returns bytes done.
    private fun sample(r: Running, final: Boolean, elapsedNanos: Long = 0, lastDone: Long = -1): Long? {
        if (r.nativeId < 0) return null
        val p = backend.progress(r.nativeId)
        if (p.size < 6) return null
        val (done, total, archive, read, readTotal) = listOf(p[0], p[1], p[2], p[3], p[4])
        update(r.taskId) { t ->
            val speed = if (!final && lastDone >= 0 && elapsedNanos > 0 && t.phase != TaskPhase.CHECKING) {
                val instant = ((done - lastDone).coerceAtLeast(0) * 1_000_000_000L) / elapsedNanos
                if (t.speed == 0L) instant else (t.speed * 7 + instant * 3) / 10
            } else {
                t.speed
            }
            val eta = if (speed > 0 && total > done) (total - done) / speed else null
            t.copy(
                bytesDone = done,
                bytesTotal = total,
                archiveLeft = archive,
                readDone = read,
                readTotal = readTotal,
                speed = speed,
                etaSeconds = eta,
            )
        }
        return done
    }

    private fun apply(r: Running, update: EngineUpdate) {
        val id = r.taskId
        when (update) {
            EngineUpdate.Checking -> update(id) { it.copy(phase = if (it.phase == TaskPhase.PAUSING) it.phase else TaskPhase.CHECKING) }
            is EngineUpdate.Unlocked -> update(id) { t ->
                // Kept in memory only, so a pause and resume doesn't ask again.
                val req = when (val q = t.request) {
                    is TaskRequest.Extract -> q.copy(password = update.password)
                    is TaskRequest.Test -> q.copy(password = update.password)
                    else -> q
                }
                t.copy(request = req)
            }
            is EngineUpdate.Planned -> update(id) { it.copy(plan = update.plan) }
            is EngineUpdate.NoSpace -> {
                r.sawTerminal = true
                update(id) { it.copy(phase = TaskPhase.NO_SPACE, plan = update.plan, finishedAt = now()) }
            }
            EngineUpdate.Verifying -> update(id) { it.copy(phase = if (it.phase == TaskPhase.PAUSING) it.phase else TaskPhase.VERIFYING) }
            is EngineUpdate.Working -> update(id) {
                it.copy(
                    phase = if (it.phase == TaskPhase.PAUSING) it.phase else TaskPhase.WORKING,
                    output = update.output,
                    keepArchive = update.keep,
                    solidBlock = update.block,
                    resumable = true,
                )
            }
            EngineUpdate.Paused -> {
                r.sawTerminal = true
                update(id) { it.copy(phase = TaskPhase.PAUSED, finishedAt = now(), resumable = true) }
            }
            is EngineUpdate.Extracted -> {
                r.sawTerminal = true
                update(id) {
                    it.copy(phase = TaskPhase.EXTRACTED, output = update.output, keepArchive = update.keep, resumable = false, finishedAt = now(), etaSeconds = null)
                }
            }
            is EngineUpdate.Tested -> {
                r.sawTerminal = true
                update(id) { it.copy(phase = TaskPhase.TESTED, entries = update.entries, finishedAt = now()) }
            }
            is EngineUpdate.Restored -> {
                r.sawTerminal = true
                update(id) {
                    it.copy(
                        phase = TaskPhase.RESTORED,
                        entries = update.entries,
                        output = update.output,
                        kept = update.kept,
                        setAside = update.setAside,
                        resumable = false,
                        finishedAt = now(),
                    )
                }
                // The extraction it undid is no longer resumable.
                _tasks.update { list ->
                    list.filterNot { it.id != id && it.kind == TaskKind.EXTRACT && it.request.archive == find(id)?.request?.archive && !it.phase.isActive }
                }
            }
            is EngineUpdate.Failed -> {
                r.sawTerminal = true
                update(id) {
                    it.copy(
                        // A Pause tapped so early that the engine's next update overwrote "pausing" still ends as paused.
                        phase = if (r.stopRequested) TaskPhase.PAUSED else TaskPhase.FAILED,
                        message = update.message,
                        resumable = update.resumable,
                        finishedAt = now(),
                    )
                }
            }
        }
    }

    private inner class Listener(private val r: Running) : NativeListener {
        override fun onUpdate(json: String) {
            val update = runCatching { EngineJson.decodeFromString(EngineUpdate.serializer(), json) }.getOrNull() ?: return
            apply(r, update)
        }

        override fun askPassword(wrong: Boolean): String? {
            if (r.stopRequested) return null
            val answer = CompletableDeferred<String?>()
            r.passwordAnswer = answer
            return try {
                // This is the engine's own thread, never the main thread.
                runBlocking {
                    promptLock.withLock {
                        if (r.stopRequested || answer.isCompleted) return@withLock null
                        _prompt.value = TaskPrompt.Password(r.taskId, find(r.taskId)?.name.orEmpty(), wrong)
                        try {
                            answer.await()
                        } finally {
                            _prompt.update { current -> if (current?.taskId == r.taskId) null else current }
                        }
                    }
                }
            } finally {
                r.passwordAnswer = null
            }
        }

        override fun confirmReplace(json: String): String? {
            if (r.stopRequested) return null
            val question = runCatching { EngineJson.decodeFromString(ReplaceQuestion.serializer(), json) }.getOrNull() ?: return null
            val answer = CompletableDeferred<ReplaceAnswer?>()
            r.replaceAnswer = answer
            val got = try {
                runBlocking {
                    promptLock.withLock {
                        if (r.stopRequested || answer.isCompleted) return@withLock null
                        _prompt.value = TaskPrompt.Replace(r.taskId, find(r.taskId)?.name.orEmpty(), question)
                        try {
                            answer.await()
                        } finally {
                            _prompt.update { current -> if (current?.taskId == r.taskId) null else current }
                        }
                    }
                }
            } finally {
                r.replaceAnswer = null
            }
            return got?.let { EngineJson.encodeToString(ReplaceAnswer.serializer(), it) }
        }

        override fun onFinished() {
            r.done.complete(Unit)
        }
    }

    // Asks for the state file to be written; one writer writes the latest state, in order.
    private fun save() {
        if (stateFile != null) saves.trySend(Unit)
    }

    private suspend fun writer() {
        val file = stateFile ?: return
        // Writing before the saved tasks are read back would overwrite them with nothing.
        restored.await()
        for (unused in saves) {
            val keep = _tasks.value.filter {
                it.kind == TaskKind.EXTRACT && (it.phase.isActive || it.phase == TaskPhase.PAUSED || it.phase == TaskPhase.NO_SPACE || (it.phase == TaskPhase.FAILED && it.resumable))
            }.map { t ->
                val req = (t.request as TaskRequest.Extract).copy(password = null)
                SavedTask(req, t.name, t.output, t.keepArchive)
            }
            withContext(Dispatchers.IO) {
                runCatching {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.path + ".tmp")
                    tmp.writeText(EngineJson.encodeToString(ListSerializer(SavedTask.serializer()), keep))
                    // Replaces in one step, so a reader never finds the file missing.
                    java.nio.file.Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                }
            }
        }
    }

    private suspend fun restoreSaved() {
        val file = stateFile ?: return
        val saved = withContext(Dispatchers.IO) {
            runCatching { EngineJson.decodeFromString(ListSerializer(SavedTask.serializer()), file.readText()) }.getOrDefault(emptyList())
        }
        val found = saved.mapNotNull { s ->
            val record = withContext(Dispatchers.IO) { backend.progressOf(s.request.archive).getOrNull() } ?: return@mapNotNull null
            TaskState(
                id = ids.getAndIncrement(),
                kind = TaskKind.EXTRACT,
                request = s.request,
                name = s.name,
                phase = TaskPhase.PAUSED,
                output = record.output,
                keepArchive = record.keep,
                // How much is done is only known once it runs again, so no bar is shown.
                bytesTotal = 0,
                resumable = true,
                interrupted = true,
                message = null,
            )
        }
        if (found.isNotEmpty()) {
            _tasks.update { list -> found.filter { f -> list.none { it.request.archive == f.request.archive } } + list }
        }
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        const val MAX_CONCURRENT_TASKS = 3

        private fun normalizePath(path: String): String =
            File(path).absolutePath.replace('\\', '/').trimEnd('/')

        private fun samePath(a: String, b: String): Boolean =
            normalizePath(a) == normalizePath(b)

        private fun withinPath(path: String, root: String): Boolean {
            val p = normalizePath(path)
            val r = normalizePath(root)
            return p == r || p.startsWith("$r/")
        }
    }
}
