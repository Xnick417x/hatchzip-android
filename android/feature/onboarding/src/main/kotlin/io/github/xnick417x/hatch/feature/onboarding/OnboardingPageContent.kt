package io.github.xnick417x.hatch.feature.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// What the pages need to know about permissions; read by the stateful wrapper.
data class AccessUi(
    val storageGranted: Boolean,
    val notificationsGranted: Boolean,
    val notificationsBlocked: Boolean,
)

// How a page arranges its picture and its text for the window it is in.
internal data class PageStyle(
    // Picture on the left, text on the right.
    val sideBySide: Boolean,
    // Height is scarce, so the picture shrinks.
    val short: Boolean,
) {
    val iconSize: Dp get() = if (short) 96.dp else 160.dp
    val textAlign: TextAlign get() = if (sideBySide) TextAlign.Start else TextAlign.Center
    val horizontal: Alignment.Horizontal get() = if (sideBySide) Alignment.Start else Alignment.CenterHorizontally
}

internal class PageActions(
    val onAllowStorage: () -> Unit,
    val onDeferStorage: () -> Unit,
    val onAllowNotifications: () -> Unit,
    val onOpenNotificationSettings: () -> Unit,
)

@Composable
internal fun OnboardingPageBody(
    page: OnboardingPage,
    state: OnboardingUiState,
    access: AccessUi,
    style: PageStyle,
    actions: PageActions,
    modifier: Modifier = Modifier,
) {
    PageFrame(
        style = style,
        modifier = modifier,
        illustration = { Illustration(page, access, style) },
    ) {
        when (page) {
            OnboardingPage.WELCOME -> WelcomeText(state, style)
            OnboardingPage.HOW_IT_WORKS -> HowItWorksText(style)
            OnboardingPage.STORAGE -> StorageText(state, access, style, actions)
            OnboardingPage.NOTIFICATIONS -> NotificationsText(access, style, actions)
            OnboardingPage.READY -> ReadyText(state, access, style)
        }
    }
}

// Both halves scroll on their own and stay centered while they fit, so a short landscape window or a 200% font never cuts anything off.
@Composable
private fun PageFrame(
    style: PageStyle,
    modifier: Modifier,
    illustration: @Composable () -> Unit,
    text: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (style.sideBySide) {
            Row(
                Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxSize().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                CenteredScroll(Modifier.weight(1f), Alignment.CenterHorizontally) { illustration() }
                CenteredScroll(Modifier.weight(1f), Alignment.Start, content = text)
            }
        } else {
            CenteredScroll(
                Modifier.widthIn(max = MAX_READING_WIDTH).fillMaxSize().padding(horizontal = 24.dp),
                Alignment.CenterHorizontally,
            ) {
                Box(Modifier.padding(vertical = 16.dp)) { illustration() }
                text()
            }
        }
    }
}

@Composable
private fun CenteredScroll(
    modifier: Modifier,
    horizontal: Alignment.Horizontal,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val minHeight = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = minHeight).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = horizontal,
                content = content,
            )
        }
    }
}

@Composable
private fun Illustration(page: OnboardingPage, access: AccessUi, style: PageStyle) {
    when (page) {
        OnboardingPage.WELCOME -> IconIllustration(Icons.Outlined.FolderZip, style.iconSize)
        OnboardingPage.HOW_IT_WORKS -> HatchBarsIllustration(
            description = stringResource(R.string.onboarding_how_illustration),
            archiveLabel = stringResource(R.string.onboarding_how_archive),
            outputLabel = stringResource(R.string.onboarding_how_output),
        )
        OnboardingPage.STORAGE -> IconIllustration(
            if (access.storageGranted) Icons.Outlined.TaskAlt else Icons.Outlined.FolderSpecial,
            style.iconSize,
        )
        OnboardingPage.NOTIFICATIONS -> IconIllustration(Icons.Outlined.NotificationsActive, style.iconSize)
        OnboardingPage.READY -> IconIllustration(
            Icons.Outlined.TaskAlt,
            style.iconSize,
            container = MaterialTheme.colorScheme.tertiaryContainer,
            content = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
}

@Composable
private fun Title(text: String, style: PageStyle) {
    Text(
        text,
        style = if (style.short) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
        textAlign = style.textAlign,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Body(text: String, style: PageStyle) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = style.textAlign,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun WelcomeText(state: OnboardingUiState, style: PageStyle) {
    Title(stringResource(R.string.onboarding_welcome_title), style)
    Body(stringResource(R.string.onboarding_welcome_body), style)
    if (state.engineAvailable) {
        Text(
            stringResource(R.string.onboarding_welcome_formats),
            style = MaterialTheme.typography.titleSmall,
            textAlign = style.textAlign,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, style.horizontal),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.formats.forEach { FormatTag(stringResource(it.label)) }
        }
    } else {
        EngineMissingCard()
    }
}

private val FormatLabel.label: Int
    get() = when (this) {
        FormatLabel.ZIP -> R.string.onboarding_format_zip
        FormatLabel.SEVEN_ZIP -> R.string.onboarding_format_7z
        FormatLabel.RAR -> R.string.onboarding_format_rar
        FormatLabel.TAR -> R.string.onboarding_format_tar
        FormatLabel.TAR_GZ -> R.string.onboarding_format_tar_gz
        FormatLabel.TAR_XZ -> R.string.onboarding_format_tar_xz
        FormatLabel.SPLIT -> R.string.onboarding_format_split
    }

@Composable
private fun FormatTag(text: String) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun EngineMissingCard() {
    NoteCard(
        icon = Icons.Outlined.ErrorOutline,
        title = stringResource(R.string.onboarding_engine_missing_title),
        body = stringResource(R.string.onboarding_engine_missing_body),
        container = MaterialTheme.colorScheme.errorContainer,
        content = MaterialTheme.colorScheme.onErrorContainer,
    )
}

@Composable
private fun HowItWorksText(style: PageStyle) {
    Title(stringResource(R.string.onboarding_how_title), style)
    Body(stringResource(R.string.onboarding_how_body), style)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PointRow(Icons.Outlined.Storage, stringResource(R.string.onboarding_how_check))
        PointRow(Icons.Outlined.Shield, stringResource(R.string.onboarding_how_margin))
        PointRow(Icons.Outlined.PauseCircle, stringResource(R.string.onboarding_how_pause))
        PointRow(Icons.Outlined.Inventory2, stringResource(R.string.onboarding_how_keep))
    }
}

@Composable
private fun PointRow(
    icon: ImageVector,
    text: String,
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun StorageText(state: OnboardingUiState, access: AccessUi, style: PageStyle, actions: PageActions) {
    Title(stringResource(R.string.onboarding_storage_title), style)
    Body(stringResource(R.string.onboarding_storage_body), style)
    PointRow(Icons.Outlined.CloudOff, stringResource(R.string.onboarding_storage_private))
    if (access.storageGranted) {
        Granted(stringResource(R.string.onboarding_storage_granted))
    } else {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, style.horizontal),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = actions.onAllowStorage) { Text(stringResource(R.string.onboarding_storage_allow)) }
            if (!state.storageDeferred) {
                TextButton(onClick = actions.onDeferStorage) { Text(stringResource(R.string.onboarding_storage_not_now)) }
            }
        }
        if (state.storageDeferred) {
            NoteCard(
                icon = Icons.Outlined.Info,
                title = stringResource(R.string.onboarding_storage_deferred_title),
                body = stringResource(R.string.onboarding_storage_deferred_body),
                container = MaterialTheme.colorScheme.secondaryContainer,
                content = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun NotificationsText(access: AccessUi, style: PageStyle, actions: PageActions) {
    Title(stringResource(R.string.onboarding_notifications_title), style)
    Body(stringResource(R.string.onboarding_notifications_body), style)
    when {
        access.notificationsGranted -> Granted(stringResource(R.string.onboarding_notifications_granted))
        access.notificationsBlocked -> {
            Body(stringResource(R.string.onboarding_notifications_blocked), style)
            OutlinedButton(onClick = actions.onOpenNotificationSettings) {
                Text(stringResource(R.string.onboarding_notifications_settings))
            }
        }
        else -> {
            Button(onClick = actions.onAllowNotifications) {
                Text(stringResource(R.string.onboarding_notifications_allow))
            }
            Text(
                stringResource(R.string.onboarding_notifications_optional),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = style.textAlign,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ReadyText(state: OnboardingUiState, access: AccessUi, style: PageStyle) {
    Title(stringResource(R.string.onboarding_ready_title), style)
    Body(stringResource(R.string.onboarding_ready_body), style)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StatusRow(
            ok = access.storageGranted,
            text = stringResource(
                if (access.storageGranted) R.string.onboarding_ready_storage_on else R.string.onboarding_ready_storage_off,
            ),
        )
        if (OnboardingPage.NOTIFICATIONS in state.pages) {
            StatusRow(
                ok = access.notificationsGranted,
                text = stringResource(
                    if (access.notificationsGranted) R.string.onboarding_ready_notifications_on else R.string.onboarding_ready_notifications_off,
                ),
            )
        }
        StatusRow(
            ok = state.engineAvailable,
            text = stringResource(
                if (state.engineAvailable) R.string.onboarding_ready_engine_on else R.string.onboarding_ready_engine_off,
            ),
            problem = !state.engineAvailable,
        )
    }
}

@Composable
private fun StatusRow(ok: Boolean, text: String, problem: Boolean = false) {
    PointRow(
        icon = when {
            ok -> Icons.Filled.CheckCircle
            problem -> Icons.Outlined.ErrorOutline
            else -> Icons.Outlined.Info
        },
        text = text,
        tint = when {
            ok -> MaterialTheme.colorScheme.primary
            problem -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

@Composable
private fun Granted(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun NoteCard(icon: ImageVector, title: String, body: String, container: Color, content: Color) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

internal val MAX_CONTENT_WIDTH = 840.dp
internal val MAX_READING_WIDTH = 720.dp
