package io.github.xnick417x.hatch.app

import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.HalfExtracted
import java.io.File

// What a running extraction may not have changed under it: its archive with every volume of the set and the progress files beside it, and its output. Kept apart from the app class so the rules are tested on their own.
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
        // A test writes nothing; a restore writes into the run's output, once that is known.
        if (request !is TaskRequest.Extract) {
            val out = task.output ?: return false
            return within(out, touched) || within(touched, out)
        }
        val out = task.output ?: parent
        // Moving or deleting the output folder, or a folder around it.
        if (within(out, touched)) return true
        val writes = request.writes
        return if (sameFolder(out, parent) && writes != null) {
            // Extracting next to the archive, into a top folder or file the app named: the rest of the folder stays usable while it runs. Shared storage ignores case, so an existing folder that differs only in case is the one being written.
            within(touched, writes, ignoreCase = true)
        } else {
            // Otherwise everything in the output folder counts, which for a run next to the archive whose top name isn't known is the archive's whole folder.
            within(touched, out)
        }
    }

    // Whether [path] is [root] or inside it.
    fun within(path: String, root: String, ignoreCase: Boolean = false): Boolean {
        val p = File(path).absolutePath.replace('\\', '/').trimEnd('/')
        val r = File(root).absolutePath.replace('\\', '/').trimEnd('/')
        return p.equals(r, ignoreCase) || p.startsWith("$r/", ignoreCase)
    }

    private fun sameFolder(a: String, b: String) = within(a, b) && within(b, a)
}
