package io.github.xnick417x.hatch.engine

// The functions in `crates/android/src/lib.rs`. Every call that can fail returns JSON, `{"ok": ...}` or `{"error": {"kind": ..., "message": ...}}`; [EngineBackend] reads it. Ids are table keys on the Rust side, so a stale one is an error rather than a crash.
internal object NativeBridge {
    init {
        System.loadLibrary("hatchzip_android")
    }

    @JvmStatic external fun init(stateDir: String): String
    @JvmStatic external fun locate(path: String): String
    @JvmStatic external fun progressOf(path: String): String
    @JvmStatic external fun readsNew(): Long
    @JvmStatic external fun readsGet(id: Long): LongArray
    @JvmStatic external fun readsFree(id: Long)
    @JvmStatic external fun open(path: String, password: String?, reads: Long): String
    @JvmStatic external fun list(handle: Long, dir: String): String
    @JvmStatic external fun search(handle: Long, query: String, limit: Int): String
    @JvmStatic external fun close(handle: Long)
    @JvmStatic external fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long): String
    @JvmStatic external fun start(request: String, listener: NativeListener): String
    @JvmStatic external fun progress(id: Long): LongArray
    @JvmStatic external fun stop(id: Long)
    @JvmStatic external fun free(id: Long)
    @JvmStatic external fun compressNew(): Long
    @JvmStatic external fun compressProgress(id: Long): LongArray
    @JvmStatic external fun compressStop(id: Long)
    @JvmStatic external fun compressFree(id: Long)
    @JvmStatic external fun compressRun(request: String, opId: Long): String
    @JvmStatic external fun extractExtra(archive: String, outputDir: String, opId: Long): String
    @JvmStatic external fun extractEntry(handle: Long, entryPath: String, destPath: String): String
    @JvmStatic external fun extractFolder(handle: Long, folderPath: String, destDir: String): String
}

// Called on the task's own native thread. [askPassword] and [confirmReplace] may block until the person answers; returning null means they gave up.
interface NativeListener {
    fun onUpdate(json: String)
    fun askPassword(wrong: Boolean): String?
    fun confirmReplace(json: String): String?
    fun onFinished()
}
