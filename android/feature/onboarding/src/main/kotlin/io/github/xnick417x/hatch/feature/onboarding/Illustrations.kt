package io.github.xnick417x.hatch.feature.onboarding

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// A large icon on a tinted disc; vectors only, so it stays sharp at every size. Purely decorative: the page title next to it already says the same thing.
@Composable
internal fun IconIllustration(
    icon: ImageVector,
    size: Dp,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Surface(shape = CircleShape, color = container, modifier = Modifier.size(size)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(size * 0.45f))
            }
        }
    }
}

// The idea of the app in one picture: as the archive bar empties, the output bar fills by the same amount, so the total space taken never grows much.
@Composable
internal fun HatchBarsIllustration(description: String, archiveLabel: String, outputLabel: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "hatch")
    // Hold briefly at both ends so the eye can read the start and end states.
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = CYCLE_MS
                0f at 0 using LinearEasing
                0f at HOLD_MS using LinearEasing
                1f at CYCLE_MS - HOLD_MS using LinearEasing
                1f at CYCLE_MS
            },
            repeatMode = RepeatMode.Restart,
        ),
        label = "progress",
    )
    Column(
        modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(archiveLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Bar(fraction = 1f - progress, color = MaterialTheme.colorScheme.primary)
        Text(
            outputLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Bar(fraction = progress, color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
private fun Bar(fraction: Float, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
        val radius = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(color = track, cornerRadius = radius)
        val filled = size.width * fraction.coerceIn(0f, 1f)
        if (filled > 0f) {
            val left = if (rtl) size.width - filled else 0f
            drawRoundRect(color = color, topLeft = Offset(left, 0f), size = Size(filled, size.height), cornerRadius = radius)
        }
    }
}

private const val CYCLE_MS = 4_800
private const val HOLD_MS = 700
