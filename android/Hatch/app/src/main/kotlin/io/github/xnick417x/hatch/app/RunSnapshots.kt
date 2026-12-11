package io.github.xnick417x.hatch.app

import java.io.File
import java.security.MessageDigest

// What a destination held before an extraction began, kept across restarts.
internal class RunSnapshots(private val dir: File) {
    fun save(archive: String, destination: String, names: Set<String>) {
        runCatching {
            dir.mkdirs()
            val file = fileOf(archive)
            file.writeText((listOf(destination) + names).joinToString("\n"))
            prune(file)
        }
    }

    fun load(archive: String): Pair<String, Set<String>>? = runCatching {
        val lines = fileOf(archive).takeIf { it.isFile }?.readLines() ?: return null
        val destination = lines.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        destination to lines.drop(1).filter { it.isNotEmpty() }.toSet()
    }.getOrNull()

    fun drop(archive: String) {
        runCatching { fileOf(archive).delete() }
    }

    // Any spelling of the same archive finds the same snapshot.
    private fun fileOf(archive: String): File {
        val key = runCatching { File(archive).canonicalPath }.getOrDefault(archive)
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, hash)
    }

    private fun prune(newest: File) {
        val others = dir.listFiles()?.filter { it != newest }?.sortedByDescending { it.lastModified() } ?: return
        others.drop(MAX_RUNS - 1).forEach { it.delete() }
    }

    private companion object {
        const val MAX_RUNS = 20
    }
}
