package io.github.xnick417x.hatch.feature.archive

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.xnick417x.hatch.engine.ErrorKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.ui.components.HeightClass
import io.github.xnick417x.hatch.ui.components.WidthClass
import io.github.xnick417x.hatch.ui.components.WindowLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Renders the screen's states to catch layout crashes and missing wiring; the logic is tested on the ViewModel.
@RunWith(RobolectricTestRunner::class)
class ArchiveContentTest {
    @get:Rule
    val compose = createComposeRule()

    private fun ready(planResult: io.github.xnick417x.hatch.engine.SpacePlan = plan()) = ArchiveUiState(
        path = ARCHIVE,
        title = "photos.zip",
        status = ArchiveStatus.Ready,
        info = info(),
        contents = ContentsState(entries = listOf(entry("photos", dir = true))),
        options = ExtractOptions(
            destination = Destination.HERE,
            customFolder = null,
            hereAvailable = true,
            hereResult = "/storage/emulated/0/Download/photos",
            hereOutput = "/storage/emulated/0/Download",
            newFolder = "/storage/emulated/0/Download/photos",
            keepArchive = false,
            keepForced = false,
            verifyFirst = false,
            keepFree = 100,
        ),
        plan = PlanState(plan = planResult),
    )

    private fun show(state: ArchiveUiState, layout: WindowLayout, embedded: Boolean = false, actions: ArchiveActions = ArchiveActions()) {
        // Spinners and cursors never let the clock settle on their own; time moves only when a test says so.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                ArchiveContent(
                    state = state,
                    actions = actions,
                    onClose = {},
                    onOpenFolder = {},
                    embedded = embedded,
                    layout = layout,
                )
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `a phone shows the summary bar and opens the panel in a sheet`() {
        show(ready(), WindowLayout(WidthClass.COMPACT, HeightClass.MEDIUM))
        compose.onNodeWithText("photos").assertExists()
        compose.onNodeWithText("Fits, needs", substring = true).assertExists()
        compose.onNodeWithText("Next to the archive").assertDoesNotExist()
        compose.onNodeWithText("Extract").performClick()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("Next to the archive").assertExists()
        compose.onNodeWithText("There is enough space").assertExists()
        // The summary bar keeps its button; the sheet adds the panel's own.
        assertEquals(2, compose.onAllNodes(hasText("Extract") and hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    @Config(qualifiers = "w900dp-h600dp")
    fun `a tablet shows contents and the panel side by side`() {
        show(ready(plan(fits = false, normalFits = true, inPlaceFits = false)), WindowLayout(WidthClass.EXPANDED, HeightClass.MEDIUM))
        compose.onNodeWithText("photos").assertExists()
        compose.onNodeWithText("Not enough space").assertExists()
        compose.onNodeWithText("Keep the archive instead").assertExists()
        compose.onNodeWithText("Extract").assertIsNotEnabled()
        compose.onNodeWithText("Test").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp")
    fun `an embedded pane has a close button and no back arrow`() {
        show(ready(), WindowLayout(WidthClass.EXPANDED, HeightClass.EXPANDED), embedded = true)
        compose.onNodeWithContentDescription("Close").assertExists()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithText("Next to the archive").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `a running task replaces the controls`() {
        var paused = false
        show(
            ready().copy(status = ArchiveStatus.Busy(task(3, ARCHIVE, TaskPhase.WORKING).copy(bytesDone = 50, bytesTotal = 100))),
            WindowLayout(WidthClass.COMPACT, HeightClass.MEDIUM),
            actions = ArchiveActions(pauseTask = { paused = true }),
        )
        compose.onNodeWithText("Extracting").assertExists()
        compose.onNodeWithText("Open task").assertExists()
        compose.onNodeWithText("Pause").performClick()
        assertTrue(paused)
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `a damaged archive explains and offers a retry`() {
        show(
            ArchiveUiState(ARCHIVE, "photos.zip", ArchiveStatus.Failed(ErrorKind.DAMAGED, "CRC mismatch", needsRarBuild = false)),
            WindowLayout(WidthClass.COMPACT, HeightClass.MEDIUM),
        )
        compose.onNodeWithText("The archive is damaged. Nothing was changed.").assertExists()
        compose.onNodeWithText("Try again").assertExists()
    }
}
