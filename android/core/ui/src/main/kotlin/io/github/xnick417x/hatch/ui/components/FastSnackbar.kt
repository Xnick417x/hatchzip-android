package io.github.xnick417x.hatch.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Shows a snackbar that auto-dismisses slightly faster than Material's default Short (4s) and Long (10s) timings.
suspend fun SnackbarHostState.showFastSnackbar(
    message: String,
    actionLabel: String? = null,
    withDismissAction: Boolean = false,
): SnackbarResult = coroutineScope {
    currentSnackbarData?.dismiss()
    val timeoutMs = if (actionLabel != null) 3800L else 2100L
    val timer = launch {
        delay(timeoutMs)
        currentSnackbarData?.dismiss()
    }
    try {
        showSnackbar(
            message = message,
            actionLabel = actionLabel,
            withDismissAction = withDismissAction,
            duration = SnackbarDuration.Indefinite,
        )
    } finally {
        timer.cancel()
    }
}
