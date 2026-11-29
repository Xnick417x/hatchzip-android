package io.github.xnick417x.hatch.feature.browser

import androidx.compose.runtime.Composable
import io.github.xnick417x.hatch.ui.components.EditorSource
import io.github.xnick417x.hatch.ui.components.FileEditorDialog as SharedFileEditorDialog
import io.github.xnick417x.hatch.ui.components.findMatches as sharedFindMatches
import io.github.xnick417x.hatch.ui.components.isEditableTextFile as sharedIsEditableTextFile
import io.github.xnick417x.hatch.ui.components.isHtmlFile as sharedIsHtmlFile

internal fun isHtmlFile(name: String): Boolean = sharedIsHtmlFile(name)

internal fun isEditableTextFile(name: String): Boolean = sharedIsEditableTextFile(name)

internal fun findMatches(text: String, query: String): List<Int> = sharedFindMatches(text, query)

@Composable
internal fun FileEditorDialog(
    path: String,
    initialHtmlPreview: Boolean,
    onOpenWith: (String) -> Unit,
    onShare: (String) -> Unit,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    SharedFileEditorDialog(
        source = EditorSource.LocalFile(path = path, readOnly = false),
        initialHtmlPreview = initialHtmlPreview,
        onOpenWith = { onOpenWith(path) },
        onShare = { onShare(path) },
        onSaved = onSaved,
        onDismiss = onDismiss,
    )
}
