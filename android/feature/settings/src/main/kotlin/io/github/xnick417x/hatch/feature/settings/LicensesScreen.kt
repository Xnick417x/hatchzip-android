package io.github.xnick417x.hatch.feature.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.DelayedLoadingPane
import io.github.xnick417x.hatch.ui.components.WindowLayout
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import io.github.xnick417x.hatch.ui.components.webIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LicensesScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val viewModel: LicensesViewModel = viewModel {
        LicensesViewModel(
            texts = RawLicenseTexts(context),
            rarIncluded = { withContext(Dispatchers.Default) { EngineGraph.get(context).info.rar } },
            savedState = createSavedStateHandle(),
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noApp = stringResource(R.string.settings_no_app_for_link)
    val openLink: (String) -> Unit = remember(context) {
        { url ->
            try {
                context.startActivity(webIntent(url))
            } catch (e: ActivityNotFoundException) {
                scope.launch { snackbar.showSnackbar(noApp) }
            }
        }
    }
    LicensesContent(
        state = state,
        layout = rememberWindowLayout(),
        snackbar = snackbar,
        onSelect = viewModel::select,
        onClose = viewModel::close,
        onRetry = viewModel::retry,
        onOpenLink = openLink,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun LicensesContent(
    state: LicensesUiState,
    layout: WindowLayout,
    snackbar: SnackbarHostState,
    onSelect: (String) -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onOpenLink: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected = state.selected
    // On a phone the license text replaces the list, so back returns to the list first.
    val showingDetailAlone = layout.isCompact && selected != null
    BackHandler(enabled = showingDetailAlone, onBack = onClose)

    val scrollBehavior = if (layout.isShortLandscape) {
        TopAppBarDefaults.enterAlwaysScrollBehavior()
    } else {
        TopAppBarDefaults.pinnedScrollBehavior()
    }
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (showingDetailAlone) stringResource(selected.name) else stringResource(R.string.settings_licenses_title),
                    )
                },
                navigationIcon = {
                    if (showingDetailAlone) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.settings_license_close))
                        }
                    } else {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val body = Modifier.padding(padding).fillMaxSize()
        when {
            state.loading -> DelayedLoadingPane(body)
            layout.isCompact -> if (selected != null) {
                LicenseDetail(selected, state.document, onRetry, onOpenLink, body)
            } else {
                Box(body, contentAlignment = Alignment.TopCenter) {
                    LicenseList(state, onSelect, onOpenLink, Modifier.widthIn(max = READING_WIDTH_DP.dp).fillMaxSize())
                }
            }
            else -> Row(body) {
                LicenseList(
                    state, onSelect, onOpenLink,
                    Modifier.width(if (layout.isExpanded) 360.dp else 280.dp).fillMaxHeight(),
                )
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (selected != null) {
                        LicenseDetail(selected, state.document, onRetry, onOpenLink, Modifier.fillMaxSize())
                    } else {
                        EmptyState(icon = Icons.Outlined.Gavel, title = stringResource(R.string.settings_license_pick))
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseList(
    state: LicensesUiState,
    onSelect: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier,
) {
    val openDescription = stringResource(R.string.settings_license_open_link)
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        items(state.entries, key = { it.id }) { entry ->
            val isSelected = entry.id == state.selectedId
            ListItem(
                headlineContent = { Text(stringResource(entry.name)) },
                supportingContent = {
                    Column {
                        Text(stringResource(entry.license))
                        Text(entry.url, style = MaterialTheme.typography.bodySmall)
                    }
                },
                trailingContent = {
                    IconButton(onClick = { onOpenLink(entry.url) }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = openDescription)
                    }
                },
                colors = if (isSelected) {
                    ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                } else {
                    ListItemDefaults.colors()
                },
                modifier = Modifier.clickable(role = Role.Button) { onSelect(entry.id) },
            )
        }
    }
}

@Composable
private fun LicenseDetail(
    entry: LicenseEntry,
    document: LicenseDocument,
    onRetry: () -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier,
) {
    when (document) {
        LicenseDocument.None, LicenseDocument.Loading -> DelayedLoadingPane(modifier)
        LicenseDocument.Failed -> EmptyState(
            icon = Icons.Outlined.ErrorOutline,
            title = stringResource(R.string.settings_license_load_failed),
            modifier = modifier,
            action = { Button(onClick = onRetry) { Text(stringResource(R.string.settings_retry)) } },
        )
        is LicenseDocument.Loaded -> Box(modifier, contentAlignment = Alignment.TopCenter) {
            // Keyed so a different entry starts at the top instead of the old scroll offset.
            key(entry.id) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .widthIn(max = READING_WIDTH_DP.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    Text(stringResource(entry.name), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        stringResource(entry.license),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { onOpenLink(entry.url) }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                        Text(stringResource(R.string.settings_license_open_link), modifier = Modifier.padding(start = 8.dp))
                    }
                    if (document.sections.size > 1) {
                        Text(stringResource(R.string.settings_license_or), style = MaterialTheme.typography.bodyMedium)
                    }
                    document.sections.forEach { section ->
                        Text(
                            stringResource(section.text.heading),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        SelectionContainer {
                            Text(section.body, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
