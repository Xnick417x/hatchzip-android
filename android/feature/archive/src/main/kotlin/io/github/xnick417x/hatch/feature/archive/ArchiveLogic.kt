package io.github.xnick417x.hatch.feature.archive

import androidx.annotation.StringRes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskState

// Breadcrumbs inside an archive: its name for the top, then each folder down to [dir].
fun archiveCrumbs(rootLabel: String, dir: String): List<Pair<String, String>> {
    val parts = dir.split('/').filter { it.isNotEmpty() }
    return listOf(rootLabel to "") + parts.mapIndexed { i, name -> name to parts.take(i + 1).joinToString("/") }
}

// A path as people read it: "Internal storage/Download/x" instead of "/storage/emulated/0/Download/x". Other volumes keep their full path, which is the only name they have here.
fun displayPath(path: String, internalRoot: String, internalLabel: String): String {
    val root = internalRoot.trimEnd('/')
    return when {
        root.isEmpty() -> path
        path == root -> internalLabel
        path.startsWith("$root/") -> internalLabel + path.substring(root.length)
        else -> path
    }
}

// The extract panel needs about 360 dp, and the contents next to it at least 200.
val TWO_PANE_MIN_WIDTH: Dp = 560.dp

// Two panes when there is room for them. A phone's window never gets them, even a wide one in portrait; an embedded pane goes by its own width, since the browser next to it takes part of the window.
fun useTwoPanes(availableWidth: Dp, compactWindow: Boolean, embedded: Boolean): Boolean =
    availableWidth >= TWO_PANE_MIN_WIDTH && (embedded || !compactWindow)

// The side panel grows with the screen, between what its controls need and what still reads well.
fun panelWidth(availableWidth: Dp): Dp = (availableWidth * 0.4f).coerceIn(360.dp, 420.dp)

@StringRes
fun phaseLabel(task: TaskState): Int = when (task.phase) {
    TaskPhase.QUEUED -> R.string.archive_phase_queued
    TaskPhase.CHECKING -> if (task.readTotal > 0) R.string.archive_phase_reading else R.string.archive_phase_checking
    TaskPhase.VERIFYING -> R.string.archive_phase_verifying
    TaskPhase.PAUSING -> R.string.archive_phase_pausing
    else -> when (task.kind) {
        TaskKind.EXTRACT -> R.string.archive_phase_extracting
        TaskKind.TEST -> R.string.archive_phase_testing
        TaskKind.RESTORE -> R.string.archive_phase_restoring
    }
}

// Pausing makes sense until the task has been asked to stop.
fun canPause(task: TaskState): Boolean = task.phase.isActive && task.phase != TaskPhase.PAUSING

@StringRes
fun StartBlock.message(): Int = when (this) {
    StartBlock.NO_ACCESS -> R.string.archive_block_access
    StartBlock.STARTING -> R.string.archive_block_starting
    StartBlock.NO_FOLDER -> R.string.archive_block_folder
    StartBlock.PLANNING -> R.string.archive_block_planning
    StartBlock.NO_SPACE -> R.string.archive_block_space
    StartBlock.REFUSED -> R.string.archive_block_refused
}
