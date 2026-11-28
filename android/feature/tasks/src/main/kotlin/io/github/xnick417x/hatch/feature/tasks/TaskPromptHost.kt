package io.github.xnick417x.hatch.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.engine.TaskPrompt
import io.github.xnick417x.hatch.ui.components.WindowLayout
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import java.io.File

// Shows whatever the running extraction is waiting on, wherever the person is in the app. Placed once, at the root.
@Composable
fun TaskPromptHost() {
    val app = LocalContext.current.applicationContext
    val vm: TaskPromptViewModel = viewModel(key = "hatchzip-task-prompt") {
        TaskPromptViewModel(EngineGraph.get(app).tasks)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    when (val prompt = state.prompt) {
        is TaskPrompt.Password -> PasswordDialog(
            prompt = prompt,
            onSubmit = { vm.submitPassword(prompt.taskId, it) },
            onCancel = { vm.cancelPassword(prompt.taskId) },
        )
        is TaskPrompt.Replace -> ReplaceDialog(
            prompt = prompt,
            draft = state.draft,
            onChooseAll = vm::chooseAll,
            onChoosePerFile = vm::choosePerFile,
            onChooseFile = vm::chooseFile,
            onConfirm = vm::confirmReplace,
            onCancel = vm::cancelReplace,
        )
        null -> Unit
    }
}

@Composable
fun PasswordDialog(
    prompt: TaskPrompt.Password,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    // Plain remember, not rememberSaveable: the saved state is written to disk, and a password must never be.
    var password by remember(prompt) { mutableStateOf("") }
    var visible by remember(prompt) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(prompt) { focus.requestFocus() }
    val submit = { if (password.isNotEmpty()) onSubmit(password) }
    AlertDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false),
        icon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.tasks_password_title, prompt.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.tasks_password_text))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.tasks_password_label)) },
                    singleLine = true,
                    isError = prompt.wrong,
                    supportingText = if (prompt.wrong) {
                        { Text(stringResource(R.string.tasks_password_wrong)) }
                    } else {
                        null
                    },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = stringResource(if (visible) R.string.tasks_password_hide else R.string.tasks_password_show),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = password.isNotEmpty()) { Text(stringResource(R.string.tasks_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.tasks_cancel)) }
        },
    )
}

// Shows a path from the archive's top, the way the person thinks of the files.
private fun displayPath(path: String): String = path.trimStart('/')

@Composable
fun ReplaceDialog(
    prompt: TaskPrompt.Replace,
    draft: ReplaceDraft,
    onChooseAll: (FileChoice) -> Unit,
    onChoosePerFile: () -> Unit,
    onChooseFile: (String, FileChoice) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    layout: WindowLayout = rememberWindowLayout(),
) {
    val question = prompt.question
    val count = question.existing.size
    val folderName = File(question.output).name.ifEmpty { question.output }
    val title = pluralStringResource(R.plurals.tasks_replace_title, count, count, folderName)
    // A phone held sideways has too little height for a fixed heading, so it scrolls with the rest.
    val titleInList = layout.isCompact || layout.isShortLandscape
    val body: @Composable (Modifier, PaddingValues) -> Unit = { modifier, padding ->
        ReplaceBody(prompt, draft, titleInList, onChooseAll, onChoosePerFile, onChooseFile, modifier, padding)
    }
    // Back and a tap outside both mean Cancel, which leaves every file as it is.
    if (layout.isCompact) {
        Dialog(
            onDismissRequest = onCancel,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(prompt.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                        navigationIcon = {
                            IconButton(onClick = onCancel) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.tasks_replace_close))
                            }
                        },
                        actions = {
                            TextButton(onClick = onConfirm) { Text(stringResource(R.string.tasks_replace_confirm)) }
                        },
                    )
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    body(Modifier.weight(1f), PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp))
                }
            }
        }
    } else {
        Dialog(
            onDismissRequest = onCancel,
            // Choices for thousands of files are too much to lose to a stray tap beside the dialog.
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .padding(24.dp)
                    .widthIn(max = 560.dp)
                    .then(if (draft.perFile) Modifier.fillMaxHeight() else Modifier),
            ) {
                Column {
                    if (!titleInList) {
                        Text(
                            title,
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp),
                        )
                    }
                    body(Modifier.weight(1f, fill = false), PaddingValues(start = 24.dp, end = 24.dp, top = if (titleInList) 16.dp else 0.dp))
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = onCancel) { Text(stringResource(R.string.tasks_cancel)) }
                        TextButton(onClick = onConfirm) { Text(stringResource(R.string.tasks_replace_confirm)) }
                    }
                }
            }
        }
    }
}

// One lazy list for the explanation, the choices and the files, so a list of thousands only composes the rows on screen and the whole dialog scrolls as one.
@Composable
private fun ReplaceBody(
    prompt: TaskPrompt.Replace,
    draft: ReplaceDraft,
    // The full-screen version has no room for the question in its top bar, so it heads the list.
    showTitle: Boolean,
    onChooseAll: (FileChoice) -> Unit,
    onChoosePerFile: () -> Unit,
    onChooseFile: (String, FileChoice) -> Unit,
    modifier: Modifier,
    padding: PaddingValues,
) {
    val question = prompt.question
    val count = question.existing.size
    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = padding) {
        if (showTitle) {
            item(key = "title") {
                val folderName = File(question.output).name.ifEmpty { question.output }
                Text(
                    pluralStringResource(R.plurals.tasks_replace_title, count, count, folderName),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                )
            }
        }
        item(key = "text") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                Text(stringResource(R.string.tasks_replace_text), style = MaterialTheme.typography.bodyMedium)
                Text(
                    question.output,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (question.removesArchive) {
                    Text(
                        stringResource(R.string.tasks_replace_removes_archive),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
        item(key = "choices") {
            Column(Modifier.selectableGroup()) {
                ChoiceRow(
                    title = stringResource(R.string.tasks_replace_all_replace),
                    text = stringResource(R.string.tasks_replace_all_replace_text),
                    selected = !draft.perFile && draft.all == FileChoice.REPLACE,
                    onClick = { onChooseAll(FileChoice.REPLACE) },
                )
                ChoiceRow(
                    title = stringResource(R.string.tasks_replace_all_keep),
                    text = stringResource(R.string.tasks_replace_all_keep_text),
                    selected = !draft.perFile && draft.all == FileChoice.KEEP,
                    onClick = { onChooseAll(FileChoice.KEEP) },
                )
                ChoiceRow(
                    title = stringResource(R.string.tasks_replace_all_both),
                    text = stringResource(R.string.tasks_replace_all_both_text),
                    selected = !draft.perFile && draft.all == FileChoice.BOTH,
                    onClick = { onChooseAll(FileChoice.BOTH) },
                )
                ChoiceRow(
                    title = stringResource(R.string.tasks_replace_each),
                    text = stringResource(R.string.tasks_replace_each_text),
                    selected = draft.perFile,
                    onClick = onChoosePerFile,
                )
            }
        }
        if (draft.perFile) {
            item(key = "divider") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            items(question.existing, key = { it }, contentType = { "file" }) { path ->
                FileChoiceRow(path, draft.choiceFor(path)) { onChooseFile(path, it) }
            }
        }
    }
}

@Composable
private fun ChoiceRow(title: String, text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 16.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val FileChoices = listOf(FileChoice.REPLACE, FileChoice.KEEP, FileChoice.BOTH)

@Composable
private fun FileChoiceRow(path: String, choice: FileChoice, onChoose: (FileChoice) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            displayPath(path),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.MiddleEllipsis,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            FileChoices.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = choice == option,
                    onClick = { onChoose(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, FileChoices.size),
                    // The check mark would squeeze the labels at large font sizes; the fill already shows the choice.
                    icon = {},
                ) {
                    Text(
                        stringResource(
                            when (option) {
                                FileChoice.REPLACE -> R.string.tasks_replace_choice_replace
                                FileChoice.KEEP -> R.string.tasks_replace_choice_keep
                                FileChoice.BOTH -> R.string.tasks_replace_choice_both
                            },
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
