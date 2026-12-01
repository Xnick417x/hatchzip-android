package io.github.xnick417x.hatch.feature.browser

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay

internal const val LOADING_HOLD_MS = 160L
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

// Into a subfolder ([direction] > 0) the new listing slides in from the right, back up (< 0) it comes from the left, and a jump elsewhere (0) just fades. Short, decelerating moves so fast tapping never waits on an animation.
internal fun folderTransition(direction: Int): ContentTransform {
    if (direction == 0) {
        return fadeIn(tween(180, delayMillis = 40)) togetherWith fadeOut(tween(90))
    }
    val sign = if (direction > 0) 1 else -1
    val enter = fadeIn(tween(200, delayMillis = 40, easing = LinearOutSlowInEasing)) +
        slideInHorizontally(tween(280, easing = EmphasizedDecelerate)) { sign * it / 10 }
    val exit = fadeOut(tween(100, easing = FastOutLinearInEasing)) +
        slideOutHorizontally(tween(280, easing = EmphasizedDecelerate)) { -sign * it / 20 }
    return ContentTransform(targetContentEnter = enter, initialContentExit = exit, sizeTransform = SizeTransform(clip = false))
}

// Folder change motion for the App Storage and network browsers, matching the main browser. [view] carries everything one folder's body draws, so a leaving folder keeps its own items while the next slides in, and the last listing stays up briefly while the next one loads.
@Composable
internal fun <T> FolderTransitionHost(
    view: T,
    keyOf: (T) -> Any?,
    depthOf: (T) -> Int,
    loadingOf: (T) -> Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    var shown by remember { mutableStateOf(view) }
    val holdUntil = remember(keyOf(view)) { SystemClock.uptimeMillis() + LOADING_HOLD_MS }
    LaunchedEffect(view, holdUntil) {
        val leaving = keyOf(view) != keyOf(shown) && !loadingOf(shown)
        if (leaving && loadingOf(view)) delay(holdUntil - SystemClock.uptimeMillis())
        shown = view
    }
    AnimatedContent(
        targetState = shown,
        contentKey = keyOf,
        transitionSpec = { folderTransition(depthOf(targetState).compareTo(depthOf(initialState))) },
        modifier = modifier,
        label = "folder",
    ) { content(it) }
}
