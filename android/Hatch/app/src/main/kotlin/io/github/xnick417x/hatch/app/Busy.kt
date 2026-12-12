package io.github.xnick417x.hatch.app

import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.HalfExtracted
import java.io.File

// What a running extraction guards: archive, volumes, progress files, output.
object Busy {
    // Whether [touched] is something [task] needs left alone.
    fun touches(task: TaskState, touched: String): Boolean {
        val archive = File(task.request.archive)
        // The archive itself, or a folder that holds it.
        if (within(archive.path, touched)) return true
        val target = File(touched)
        if (target.parent == archive.parent && HalfExtracted.inSet(archive.name, target.name)) return true
        val parent = archive.parent ?: return false
        val request = task.request
        // A test writes nothing; a restore writes into the run's output.
        if (request !is TaskRequest.Extract) {
            val out = task.output ?: return false
            return within(out, touched) || within(touched, out)
        }
        val out = task.output ?: parent
        // Moving or deleting the output folder, or a folder around it.
        if (within(out, touched)) return true
        val writes = request.writes
        return if (sameFolder(out, parent)) {
            // Beside the archive: only the known target is guarded.
            writes != null && within(touched, writes, ignoreCase = true)
        } else {
            // Own output folder: everything inside is guarded while it runs.
            within(touched, out)
        }
    }

    // Whether [path] is [root] or inside it; shared storage ignores case.
    fun within(path: String, root: String, ignoreCase: Boolean = false): Boolean {
        val p = File(path).absolutePath.replace('\\', '/').trimEnd('/')
        val r = File(root).absolutePath.replace('\\', '/').trimEnd('/')
        val anyCase = ignoreCase || p.startsWith("/storage/")
        return p.equals(r, anyCase) || p.startsWith("$r/", anyCase)
    }

    private fun sameFolder(a: String, b: String) = within(a, b) && within(b, a)
}
