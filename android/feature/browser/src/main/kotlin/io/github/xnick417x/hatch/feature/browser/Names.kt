package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.files.ArchiveFormat
import io.github.xnick417x.hatch.files.ClipContent
import io.github.xnick417x.hatch.files.ClipMode
import io.github.xnick417x.hatch.files.Volume
import java.util.Locale

// Pure rules about paths and names. They live outside the ViewModel so they can be tested on the JVM without any fake.

// True when [path] is [folder] itself or anything below it.
internal fun isSameOrInside(path: String, folder: String): Boolean {
    if (path == folder) return true
    val prefix = if (folder.endsWith("/")) folder else "$folder/"
    return path.startsWith(prefix)
}

// Android paths always use "/", so these work on strings rather than java.io.File, which would also turn them into backslashes when the tests run on Windows.

internal fun parentOf(path: String): String? {
    val trimmed = path.trimEnd('/')
    val i = trimmed.lastIndexOf('/')
    return when {
        trimmed.isEmpty() || i < 0 -> null
        i == 0 -> "/"
        else -> trimmed.substring(0, i)
    }
}

internal fun nameOf(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

internal fun childOf(parent: String, name: String): String = if (parent.endsWith("/")) parent + name else "$parent/$name"

private val otherAppsData = Regex(".*/Android/(data|obb)(/.*)?$")

// Another app's private folders, which no app may read or write on Android 11 and later.
internal fun isOtherAppsData(path: String): Boolean = otherAppsData.matches(path)

// The top a pane can go up to: the volume's root, or the device root for system folders.
internal fun rootOf(volume: Volume?): String = volume?.path ?: "/"

// "photo.jpg" gives "photo"; folders and names starting with a dot keep their whole name.
internal fun stemOf(name: String, isDirectory: Boolean): String {
    if (isDirectory) return name
    val lower = name.lowercase(Locale.ROOT)
    // A double extension belongs together; "logs.tar.gz" should not become "logs.tar.zip".
    for (ending in listOf(".tar.gz", ".tar.xz", ".tar.bz2", ".tar.zst", ".tar.lz4")) {
        if (lower.endsWith(ending) && name.length > ending.length) return name.dropLast(ending.length)
    }
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(0, dot) else name
}

private val archiveFolderSuffixes = listOf(
    ".tar.xz",
    ".tar.gz",
    ".tar.bz2",
    ".tar.zst",
    ".tar.lz4",
    ".txz",
    ".tgz",
    ".taz",
    ".tbz2",
    ".tbz",
    ".tzst",
    ".tlz4",
    ".zip",
    ".7z",
    ".rar",
    ".tar",
    ".xz",
    ".gz",
    ".bz2",
    ".zst",
    ".lz4",
    ".exe",
)

private val streamLayerSuffixes = listOf(".xz", ".gz", ".bz2", ".zst", ".lz4")

// Folder name for "Extract to folder", stripping split-volume and archive extensions cleanly.
internal fun archiveFolderName(fileName: String): String {
    var base = fileName
    val lastDot = base.lastIndexOf('.')
    if (lastDot > 0) {
        val ext = base.substring(lastDot + 1)
        if (ext.length >= 3 && ext.all { it.isDigit() }) {
            base = base.substring(0, lastDot)
        } else if (ext.length >= 3 && (ext[0] == 'z' || ext[0] == 'Z') && ext.drop(1).all { it.isDigit() }) {
            base = base.substring(0, lastDot)
        }
    }
    var lower = base.lowercase(Locale.ROOT)
    if (lower.endsWith(".rar")) {
        val withoutRar = lower.removeSuffix(".rar")
        val partIdx = withoutRar.lastIndexOf(".part")
        if (partIdx > 0) {
            val digits = withoutRar.substring(partIdx + ".part".length)
            if (digits.isNotEmpty() && digits.all { it.isDigit() }) {
                base = base.substring(0, partIdx)
                lower = base.lowercase(Locale.ROOT)
            }
        }
    }
    repeat(3) {
        val outer = streamLayerSuffixes.firstOrNull { lower.endsWith(it) && base.length > it.length }
        if (outer != null) {
            val inner = base.dropLast(outer.length)
            val innerLower = inner.lowercase(Locale.ROOT)
            if (archiveFolderSuffixes.any { innerLower.endsWith(it) && inner.length > it.length }) {
                base = inner
                lower = innerLower
            }
        }
    }
    val matched = archiveFolderSuffixes.firstOrNull { lower.endsWith(it) && base.length > it.length }
    if (matched != null) base = base.dropLast(matched.length)
    return if (base == fileName || base.all { it == '.' || it == ' ' }) "$fileName-extracted" else base
}

internal fun withZipExtension(name: String): String = withArchiveExtension(name, ArchiveFormat.ZIP)

// Ensures the archive filename ends with the selected format's extension.
internal fun withArchiveExtension(name: String, format: ArchiveFormat): String {
    val trimmed = name.trim()
    val ext = format.extension
    return if (trimmed.lowercase(Locale.ROOT).endsWith(ext)) trimmed else "$trimmed$ext"
}

// Replaces an existing known archive extension when switching formats in the compress dialog.
internal fun swapArchiveExtension(name: String, format: ArchiveFormat): String {
    val trimmed = name.trim()
    val lower = trimmed.lowercase(Locale.ROOT)
    val base = ArchiveFormat.entries
        .sortedByDescending { it.extension.length }
        .firstOrNull { lower.endsWith(it.extension) && trimmed.length > it.extension.length }
        ?.let { trimmed.dropLast(it.extension.length) }
        ?: trimmed
    return "$base${format.extension}"
}

// Picks the archive filename when switching formats, keeping the full source name for single-file streams like .tar -> .tar.xz.
internal fun archiveNameForFormat(
    currentName: String,
    previousFormat: ArchiveFormat,
    nextFormat: ArchiveFormat,
    singleSourceName: String? = null,
): String {
    val trimmed = currentName.trim()
    if (singleSourceName != null) {
        val prevDefault = defaultArchiveNameForSingle(singleSourceName, previousFormat)
        if (trimmed.equals(prevDefault, ignoreCase = true)) {
            return defaultArchiveNameForSingle(singleSourceName, nextFormat)
        }
    }
    if (nextFormat.singleFileOnly) {
        val lower = trimmed.lowercase(Locale.ROOT)
        val prevExt = previousFormat.extension
        val stripped = if (lower.endsWith(prevExt) && trimmed.length > prevExt.length) {
            trimmed.dropLast(prevExt.length)
        } else {
            trimmed
        }
        return "$stripped${nextFormat.extension}"
    }
    return swapArchiveExtension(trimmed, nextFormat)
}

private fun defaultArchiveNameForSingle(sourceName: String, format: ArchiveFormat): String {
    val base = if (format.singleFileOnly) sourceName else stemOf(sourceName, isDirectory = false)
    return "$base${format.extension}"
}

// The name offered when compressing: one item is named after itself, several after the folder they are in. [fallback] covers the device root, which has no name of its own.
internal fun defaultZipName(
    selected: List<Pair<String, Boolean>>,
    folderName: String,
    fallback: String = "Archive",
): String {
    val stem = when (selected.size) {
        0 -> fallback
        1 -> stemOf(selected[0].first, selected[0].second)
        else -> folderName
    }.trim().ifEmpty { fallback }
    return withZipExtension(stem)
}

// [name] if nothing in [existing] has it, otherwise "name (2).ext", "name (3).ext" and so on. Shared storage ignores case, so neither does this.
internal fun uniqueName(name: String, existing: Set<String>, isDirectory: Boolean = false): String {
    val taken = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    if (name.lowercase(Locale.ROOT) !in taken) return name
    val stem = stemOf(name, isDirectory)
    val ext = name.substring(stem.length)
    var n = 2
    while (true) {
        val candidate = "$stem ($n)$ext"
        if (candidate.lowercase(Locale.ROOT) !in taken) return candidate
        n++
    }
}

// Why a paste or a move into a folder can't happen.
internal sealed interface PasteProblem {
    // A folder can't go inside itself or one of its own subfolders.
    data class IntoItself(val name: String) : PasteProblem

    // Moving things to the folder they are already in does nothing. [count] picks the wording.
    data class SameFolder(val count: Int) : PasteProblem
}

internal fun pasteProblem(sources: List<String>, mode: ClipMode, destination: String): PasteProblem? {
    sources.firstOrNull { isSameOrInside(destination, it) }?.let { return PasteProblem.IntoItself(nameOf(it)) }
    if (mode == ClipMode.CUT && sources.isNotEmpty() && sources.all { parentOf(it) == destination }) {
        return PasteProblem.SameFolder(sources.size)
    }
    return null
}

internal fun pasteProblem(clip: ClipContent, destination: String): PasteProblem? =
    if (clip.source is io.github.xnick417x.hatch.files.ClipSource.Local) pasteProblem(clip.paths, clip.mode, destination) else null

// Why a folder can't be written to; null when it can.
internal enum class ReadOnlyReason {
    // The device's own folders, above any storage volume.
    SYSTEM,

    // Another app's private Android/data or Android/obb folder.
    OTHER_APPS,

    // A card or drive mounted read only.
    READ_ONLY_VOLUME,

    // The folder itself refuses writes.
    NOT_ALLOWED,
}

internal fun readOnlyReason(path: String, volume: Volume?, canWrite: Boolean): ReadOnlyReason? = when {
    volume == null -> ReadOnlyReason.SYSTEM
    isOtherAppsData(path) -> ReadOnlyReason.OTHER_APPS
    volume.isReadOnly -> ReadOnlyReason.READ_ONLY_VOLUME
    !canWrite -> ReadOnlyReason.NOT_ALLOWED
    else -> null
}
