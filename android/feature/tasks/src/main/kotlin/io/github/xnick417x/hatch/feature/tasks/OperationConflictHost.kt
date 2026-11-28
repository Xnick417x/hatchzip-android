package io.github.xnick417x.hatch.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.files.ConflictChoice
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.Formats
import io.github.xnick417x.hatch.ui.components.rememberFormats
import java.io.File

// Asks what to do when a copy or move finds something with the same name. Placed once, at the root, so it shows wherever the person is.
@Composable
fun OperationConflictHost() {
    val app = LocalContext.current.applicationContext
    val vm: ConflictViewModel = viewModel(key = "hatchzip-operation-conflict") {
        ConflictViewModel(FilesGraph.get(app).operations)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    state?.let { ui ->
        ConflictDialog(
            ui = ui,
            onChoose = { vm.choose(ui.operationId, it, ui.conflict) },
            onApplyToAll = { vm.setApplyToAll(ui.operationId, it) },
            onCancel = { vm.cancel(ui.operationId) },
        )
    }
}

@Composable
fun ConflictDialog(
    ui: ConflictUi,
    onChoose: (ConflictChoice) -> Unit,
    onApplyToAll: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val formats = rememberFormats()
    val c = ui.conflict
    val folder = File(c.target).parent.orEmpty()
    AlertDialog(
        // The operation is paused until there is an answer, and both ways of dismissing are too easy to do by accident for something whose only neutral answer is to stop the whole operation.
        onDismissRequest = {},
        properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false),
        title = { Text(stringResource(R.string.tasks_conflict_title, ui.name)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (folder.isNotEmpty()) {
                    Text(
                        stringResource(R.string.tasks_conflict_text, folder),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                ConflictItem(
                    label = stringResource(R.string.tasks_conflict_existing),
                    name = File(c.target).name,
                    isDirectory = c.targetIsDirectory,
                    size = c.targetSize,
                    modified = c.targetModified,
                    formats = formats,
                )
                ConflictItem(
                    label = stringResource(R.string.tasks_conflict_incoming),
                    name = File(c.source).name,
                    isDirectory = c.sourceIsDirectory,
                    size = c.sourceSize,
                    modified = c.sourceModified,
                    formats = formats,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = ui.applyToAll, onValueChange = onApplyToAll, role = Role.Checkbox),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = ui.applyToAll, onCheckedChange = null)
                    Text(
                        stringResource(R.string.tasks_conflict_apply_all),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                TextButton(onClick = { onChoose(ConflictChoice.SKIP) }) { Text(stringResource(R.string.tasks_conflict_skip)) }
                TextButton(onClick = { onChoose(ConflictChoice.KEEP_BOTH) }) { Text(stringResource(R.string.tasks_conflict_both)) }
                TextButton(onClick = { onChoose(ConflictChoice.REPLACE) }) {
                    Text(stringResource(if (ui.merges) R.string.tasks_conflict_merge else R.string.tasks_conflict_replace))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.tasks_conflict_cancel)) }
        },
    )
}

@Composable
private fun ConflictItem(
    label: String,
    name: String,
    isDirectory: Boolean,
    size: Long,
    modified: Long,
    formats: Formats,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FileIcon(FileKind.of(name, isDirectory))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            val what = if (isDirectory) stringResource(R.string.tasks_conflict_folder) else formats.size(size)
            Text(
                if (modified > 0) stringResource(R.string.tasks_conflict_detail, what, formats.dateTime(modified)) else what,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
