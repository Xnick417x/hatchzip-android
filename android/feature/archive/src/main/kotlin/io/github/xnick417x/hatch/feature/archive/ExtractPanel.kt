package io.github.xnick417x.hatch.feature.archive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.ArchiveInfo
import io.github.xnick417x.hatch.engine.ArchiveState
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.AllFilesAccessCard
import io.github.xnick417x.hatch.ui.components.rememberFormats

// Where to, how, and whether it fits; or how to continue a half-extracted archive.
@Composable
fun ExtractPanel(state: ArchiveUiState, actions: PanelActions, modifier: Modifier = Modifier) {
    val info = state.info ?: return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (info.state) {
            ArchiveState.FRESH -> FreshPanel(state, info, actions)
            ArchiveState.RESUME -> ResumePanel(state, info, actions)
            ArchiveState.ORPHAN -> OrphanPanel(state, actions)
        }
    }
}

@Composable
private fun ColumnScope.FreshPanel(state: ArchiveUiState, info: ArchiveInfo, actions: PanelActions) {
    val opts = state.options ?: return
    val a = actions.actions
    PanelTitle(stringResource(R.string.archive_extract_to))
    Column(Modifier.selectableGroup()) {
        if (opts.hereAvailable) {
            ChoiceRow(
                title = stringResource(R.string.archive_dest_here),
                detail = stringResource(R.string.archive_dest_here_loose, pretty(opts.hereOutput)),
                selected = opts.destination == Destination.HERE,
                onClick = { a.setDestination(Destination.HERE) },
            )
        }
        ChoiceRow(
            title = stringResource(R.string.archive_dest_new, opts.newFolder.substringAfterLast('/')),
            detail = pretty(opts.newFolder),
            selected = opts.destination == Destination.NEW_FOLDER,
            onClick = { a.setDestination(Destination.NEW_FOLDER) },
        )
        val custom = opts.customFolder
        ChoiceRow(
            title = stringResource(R.string.archive_dest_choose),
            detail = custom?.let { pretty(it) } ?: stringResource(R.string.archive_dest_choose_hint),
            selected = opts.destination == Destination.CUSTOM,
            onClick = { if (custom == null) actions.pickFolder() else a.setDestination(Destination.CUSTOM) },
            trailing = if (custom != null) {
                {
                    TextButton(onClick = actions.pickFolder) {
                        Text(stringResource(R.string.archive_dest_change))
                    }
                }
            } else {
                null
            },
        )
    }

    // The switches sit right under the destinations, with one-line titles where the title says it all, so the panel fits a phone screen.
    Column {
        SwitchRow(
            title = stringResource(R.string.archive_keep),
            detail = when {
                opts.keepForced -> stringResource(R.string.archive_keep_forced, info.inPlaceRefusal.orEmpty())
                opts.keepArchive -> stringResource(R.string.archive_keep_on)
                else -> stringResource(R.string.archive_keep_off)
            },
            checked = opts.keepArchive,
            enabled = !opts.keepForced,
            onChange = a.setKeepArchive,
        )
        SwitchRow(
            title = stringResource(R.string.archive_verify),
            detail = stringResource(R.string.archive_verify_body),
            checked = opts.verifyFirst,
            onChange = a.setVerifyFirst,
        )
        SwitchRow(
            title = stringResource(R.string.archive_open_when_done),
            checked = opts.openWhenDone,
            onChange = a.setOpenWhenDone,
        )
    }

    VerdictCard(state.plan, state.verdict, onRetry = a.retryPlan, onOffer = a.acceptOffer)
    if (!state.hasAccess) AllFilesAccessCard()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(
            title = stringResource(R.string.archive_remember),
            detail = stringResource(R.string.archive_remember_body),
            // Orange once on: from then on Extract starts without this panel.
            detailColor = if (opts.remember) Color(0xFFF57C00) else null,
            checked = opts.remember,
            onChange = a.setRemember,
        )
        // Test sits above, so Extract is the last, main button.
        TestButton(state.testResult, enabled = state.testBlock == null, onTest = a.test)
        Button(onClick = a.start, enabled = state.startBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.archive_extract))
        }
        BlockReason(state.startBlock)
    }
}

@Composable
private fun ColumnScope.ResumePanel(state: ArchiveUiState, info: ArchiveInfo, actions: PanelActions) {
    val formats = rememberFormats()
    val a = actions.actions
    StatusCard(
        icon = Icons.Outlined.PauseCircle,
        title = stringResource(R.string.archive_resume_title),
        container = MaterialTheme.colorScheme.tertiaryContainer,
        content = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Text(stringResource(R.string.archive_resume_left, formats.size(info.remainingSize), formats.size(info.totalSize)))
        Text(stringResource(R.string.archive_resume_going, pretty(info.output)))
        Text(stringResource(if (info.keepsArchive) R.string.archive_resume_kept else R.string.archive_resume_in_place))
    }
    VerdictCard(state.plan, state.verdict, onRetry = a.retryPlan, onOffer = a.acceptOffer)
    if (!state.hasAccess) AllFilesAccessCard()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = a.start, enabled = state.startBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.archive_continue))
        }
        // A kept archive was never changed, so there is nothing to restore.
        if (!info.keepsArchive) {
            OutlinedButton(onClick = actions.restore, enabled = state.testBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.archive_restore))
            }
        }
        BlockReason(state.startBlock)
    }
}

@Composable
private fun ColumnScope.OrphanPanel(state: ArchiveUiState, actions: PanelActions) {
    StatusCard(
        icon = Icons.Outlined.TaskAlt,
        title = stringResource(R.string.archive_orphan_title),
        container = MaterialTheme.colorScheme.secondaryContainer,
        content = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(stringResource(R.string.archive_orphan_body))
    }
    if (!state.hasAccess) AllFilesAccessCard()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = actions.actions.start, enabled = state.startBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.archive_finish))
        }
        BlockReason(state.startBlock)
    }
}

@Composable
private fun VerdictCard(
    plan: PlanState,
    verdict: SpaceVerdict?,
    onRetry: () -> Unit,
    onOffer: (ModeOffer) -> Unit,
) {
    val formats = rememberFormats()
    when {
        plan.loading -> StatusCard(
            icon = null,
            title = stringResource(R.string.archive_plan_checking),
            container = MaterialTheme.colorScheme.surfaceContainerHigh,
            content = MaterialTheme.colorScheme.onSurface,
            progress = true,
        )
        plan.error != null -> StatusCard(
            icon = Icons.Outlined.WarningAmber,
            title = stringResource(R.string.archive_plan_error),
            container = MaterialTheme.colorScheme.surfaceContainerHigh,
            content = MaterialTheme.colorScheme.onSurface,
        ) {
            Text(stringResource(R.string.archive_plan_error_body, plan.error).trim())
            TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.archive_plan_retry)) }
        }
        verdict != null -> StatusCard(
            icon = if (verdict.fits) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            title = stringResource(if (verdict.fits) R.string.archive_plan_fits else R.string.archive_plan_no_fit),
            container = if (verdict.fits) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
            content = if (verdict.fits) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
        ) {
            Text(
                stringResource(
                    R.string.archive_plan_numbers,
                    formats.size(verdict.needed),
                    formats.size(verdict.free),
                    formats.size(verdict.freeAfter),
                ),
            )
            if (verdict.keepFree > 0) Text(stringResource(R.string.archive_plan_keep_free, formats.size(verdict.keepFree)))
            verdict.notes.forEach { note -> NoteText(note, verdict.fits) }
            verdict.offer?.let { offer ->
                OutlinedButton(onClick = { onOffer(offer) }, modifier = Modifier.align(Alignment.End)) {
                    Text(
                        stringResource(
                            when (offer) {
                                ModeOffer.KEEP_ARCHIVE -> R.string.archive_offer_keep
                                ModeOffer.IN_PLACE -> R.string.archive_offer_in_place
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteText(note: SpaceNote, fits: Boolean) {
    val text = when (note) {
        SpaceNote.OtherVolume -> stringResource(R.string.archive_note_other_volume)
        SpaceNote.KeptWhole -> stringResource(R.string.archive_note_kept_whole)
        is SpaceNote.SolidBlock -> {
            val base = stringResource(R.string.archive_note_solid)
            when {
                fits -> base
                note.suggestKeep -> base + " " + stringResource(R.string.archive_note_solid_keep)
                else -> base + " " + stringResource(R.string.archive_note_solid_more)
            }
        }
        is SpaceNote.Refusal -> note.text
        is SpaceNote.FilesInTheWay ->
            pluralStringResource(R.plurals.archive_note_existing, note.count.toPluralCount(), note.count)
    }
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun StatusCard(
    icon: ImageVector?,
    title: String,
    container: Color,
    content: Color,
    progress: Boolean = false,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (progress) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                } else if (icon != null) {
                    Icon(icon, contentDescription = null)
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = if (progress || icon != null) 12.dp else 0.dp),
                )
            }
            if (body != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                ) { body() }
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ChoiceRow(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
        if (trailing != null) trailing()
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    detail: String? = null,
    detailColor: Color? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

// Test, which turns green once the archive passed (nothing more to check) and shows why when it failed.
@Composable
private fun TestButton(result: TestResult?, enabled: Boolean, onTest: () -> Unit) {
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    when (result) {
        TestResult.Passed -> {
            val green = Color(0xFF2E7D32)
            Button(
                onClick = {},
                enabled = false,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(disabledContainerColor = green, disabledContentColor = Color.White),
                modifier = wide,
            ) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                Text(stringResource(R.string.archive_test_passed), modifier = Modifier.padding(start = 8.dp))
            }
        }
        is TestResult.Failed -> {
            OutlinedButton(
                onClick = onTest,
                enabled = enabled,
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                modifier = wide,
            ) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null)
                Text(stringResource(R.string.archive_test_failed), modifier = Modifier.padding(start = 8.dp))
            }
            Text(
                result.message ?: stringResource(R.string.archive_test_failed_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        null -> OutlinedButton(onClick = onTest, enabled = enabled, modifier = wide) {
            Text(stringResource(R.string.archive_test))
        }
    }
}

@Composable
private fun BlockReason(block: StartBlock?) {
    // The verdict card already says why it doesn't fit; repeating it here would only add noise.
    if (block == null || block == StartBlock.NO_SPACE || block == StartBlock.REFUSED || block == StartBlock.PLANNING) return
    Text(
        stringResource(block.message()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// The phone layout's bottom line: the verdict in a few words and the button that opens the panel.
@Composable
fun SummaryBar(state: ArchiveUiState, onOpen: () -> Unit) {
    val formats = rememberFormats()
    val info = state.info ?: return
    val verdict = state.verdict
    val (text, button) = when (info.state) {
        ArchiveState.FRESH -> {
            val line = when {
                state.plan.loading -> stringResource(R.string.archive_summary_checking)
                verdict == null -> stringResource(R.string.archive_summary_unknown)
                verdict.fits -> stringResource(R.string.archive_summary_fits, formats.size(verdict.needed))
                else -> stringResource(R.string.archive_summary_no_fit)
            }
            line to stringResource(R.string.archive_extract)
        }
        ArchiveState.RESUME ->
            stringResource(R.string.archive_summary_resume, formats.size(info.remainingSize)) to stringResource(R.string.archive_continue)
        ArchiveState.ORPHAN -> stringResource(R.string.archive_summary_orphan) to stringResource(R.string.archive_finish)
    }
    val bad = info.state != ArchiveState.ORPHAN && verdict != null && !verdict.fits && !state.plan.loading
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                // The same insets BottomAppBar takes; they are already consumed when the app shell draws its own bar.
                .windowInsetsPadding(BottomAppBarDefaults.windowInsets)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Button(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) { Text(button) }
        }
    }
}

@Composable
private fun pretty(path: String): String =
    displayPath(path, StorageAccess.internalRoot, stringResource(R.string.archive_internal_storage))
