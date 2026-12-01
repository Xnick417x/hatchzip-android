package io.github.xnick417x.hatch.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.ui.R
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

enum class SnackbarChoice { PRIMARY, SECONDARY, DISMISSED }

// A snackbar with a second action drawn before the main one, such as Open beside Show. Only [HatchSnackbarHost] draws the second button.
class TwoActionSnackbarVisuals(
    override val message: String,
    override val actionLabel: String,
    val secondaryLabel: String,
) : SnackbarVisuals {
    override val withDismissAction: Boolean get() = true
    override val duration: SnackbarDuration get() = SnackbarDuration.Indefinite
    internal var secondaryChosen = false
}

// Like [showFastSnackbar], with two actions; a little longer on screen since there is more to read.
suspend fun SnackbarHostState.showTwoActionSnackbar(
    message: String,
    actionLabel: String,
    secondaryLabel: String,
): SnackbarChoice = coroutineScope {
    currentSnackbarData?.dismiss()
    val visuals = TwoActionSnackbarVisuals(message, actionLabel, secondaryLabel)
    val timer = launch {
        delay(4500L)
        currentSnackbarData?.dismiss()
    }
    try {
        when (showSnackbar(visuals)) {
            SnackbarResult.ActionPerformed -> if (visuals.secondaryChosen) SnackbarChoice.SECONDARY else SnackbarChoice.PRIMARY
            SnackbarResult.Dismissed -> SnackbarChoice.DISMISSED
        }
    } finally {
        timer.cancel()
    }
}

// SnackbarHost that also draws [TwoActionSnackbarVisuals]; everything else looks like the stock snackbar.
@Composable
fun HatchSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(hostState, modifier) { data ->
        val visuals = data.visuals
        if (visuals !is TwoActionSnackbarVisuals) {
            Snackbar(data)
            return@SnackbarHost
        }
        val actionColors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)
        Snackbar(
            modifier = Modifier.padding(12.dp),
            actionOnNewLine = true,
            action = {
                Row {
                    TextButton(
                        onClick = {
                            visuals.secondaryChosen = true
                            data.performAction()
                        },
                        colors = actionColors,
                    ) { Text(visuals.secondaryLabel) }
                    TextButton(onClick = { data.performAction() }, colors = actionColors) { Text(visuals.actionLabel) }
                }
            },
            dismissAction = {
                IconButton(onClick = { data.dismiss() }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.ui_close))
                }
            },
        ) { Text(visuals.message) }
    }
}
