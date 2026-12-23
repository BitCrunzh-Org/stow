package app.stow.ui.nav

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.client.sync.SyncStatus
import app.stow.ui.OpenRequest
import app.stow.ui.OpenRequests
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Spec 004 T-13 (AC-15) in the shell: "Tapping a reminder opens the app on that task's sheet; tapping the
 * daily bundle opens Today." The shell watches the app's [OpenRequests]: a Today request selects Today; a task
 * sheet request selects Today and hands the occurrence id to `onOpenTask` (the main screen passes
 * `TaskSheetFlow.openOccurrence`, which finds the occurrence in the shown plan, or opens nothing when it is
 * gone). The shell then marks the request taken, so recomposing or showing the shell again does not open it
 * a second time.
 *
 * T-13a (OQ-5, issue 180): "tapping the morning note opens Week" (AC-15): an `OpenRequest.Week` selects Week
 * and opens no sheet; a tapped question is an `OpenRequest.Today`. When Week is hidden in the view settings,
 * the shell falls back to its start view as for any hidden view.
 *
 * API (names chosen by these tests): `StowShell` gains `requests: OpenRequests` and
 * `onOpenTask: (occurrenceId: String) -> Unit`, both with defaults so the other callers stay as they are,
 * before the trailing `content`.
 */
@OptIn(ExperimentalTestApi::class)
class StowShellOpenRequestsTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val requests = OpenRequests()
    private val openedTasks = mutableListOf<String>()
    private var syncStatus by mutableStateOf<SyncStatus>(SyncStatus.Quiet)
    private var shellShown by mutableStateOf(true)

    /** The shell with Next as the start view, so opening Today is visible. */
    private fun ComposeUiTest.showShell(settings: ViewSettingsDto = ViewSettingsDto(startView = AppViewDto.NEXT)) =
        setContent {
            if (shellShown) {
                StowShell(
                    state = ShellState(settings, syncStatus, emptyList(), zone),
                    onAdd = {},
                    onSettings = {},
                    onDismissNotice = {},
                    requests = requests,
                    onOpenTask = { openedTasks += it },
                ) { view -> BasicText("content-$view") }
            }
        }

    private fun ComposeUiTest.assertShows(view: AppViewDto) {
        onNodeWithText("content-$view").assertExists()
        onNodeWithTag(ShellTags.tab(view)).assertIsSelected()
    }

    @Test
    fun `AC-15 tapping the daily bundle opens the app on Today`() =
        runComposeUiTest {
            requests.open(OpenRequest.Today)

            showShell()

            assertShows(AppViewDto.TODAY)
            onNodeWithText("content-NEXT").assertDoesNotExist()
        }

    @Test
    fun `AC-15 tapping a reminder opens Today with that task's sheet`() =
        runComposeUiTest {
            requests.open(OpenRequest.TaskSheet("occ-laundry"))

            showShell()

            assertShows(AppViewDto.TODAY)
            assertEquals(listOf("occ-laundry"), openedTasks)
        }

    @Test
    fun `AC-15 a reminder tapped while the app shows another view switches to Today and the sheet`() =
        runComposeUiTest {
            showShell()
            onNodeWithTag(ShellTags.tab(AppViewDto.WEEK)).performClick()

            runOnIdle { requests.open(OpenRequest.TaskSheet("occ-medicine")) }
            waitForIdle()

            assertShows(AppViewDto.TODAY)
            assertEquals(listOf("occ-medicine"), openedTasks)
        }

    @Test
    fun `AC-15 an opened request is marked taken`() =
        runComposeUiTest {
            requests.open(OpenRequest.TaskSheet("occ-laundry"))

            showShell()
            waitForIdle()

            assertNull(requests.pending.value)
        }

    @Test
    fun `AC-15 an opened request does not open again when the shell recomposes`() =
        runComposeUiTest {
            requests.open(OpenRequest.TaskSheet("occ-laundry"))
            showShell()
            waitForIdle()
            onNodeWithTag(ShellTags.tab(AppViewDto.WEEK)).performClick()

            runOnIdle { syncStatus = SyncStatus.Behind(null, 1) }
            waitForIdle()

            assertShows(AppViewDto.WEEK)
            assertEquals(listOf("occ-laundry"), openedTasks)
        }

    @Test
    fun `AC-15 an opened request does not open again when the shell is shown anew`() =
        runComposeUiTest {
            requests.open(OpenRequest.TaskSheet("occ-laundry"))
            showShell()
            waitForIdle()

            runOnIdle { shellShown = false }
            waitForIdle()
            runOnIdle { shellShown = true }
            waitForIdle()

            assertShows(AppViewDto.NEXT)
            assertEquals(listOf("occ-laundry"), openedTasks)
        }

    @Test
    fun `AC-15 without a tap the app opens on its start view and opens no sheet`() =
        runComposeUiTest {
            showShell()

            assertShows(AppViewDto.NEXT)
            assertEquals(emptyList(), openedTasks)
        }

    @Test
    fun `AC-15 tapping the morning note opens the app on Week`() =
        runComposeUiTest {
            requests.open(OpenRequest.Week)

            showShell()

            assertShows(AppViewDto.WEEK)
            assertEquals(emptyList(), openedTasks)
        }

    @Test
    fun `AC-15 a morning note tapped while the app shows Today switches to Week`() =
        runComposeUiTest {
            showShell(ViewSettingsDto(startView = AppViewDto.TODAY))

            runOnIdle { requests.open(OpenRequest.Week) }
            waitForIdle()

            assertShows(AppViewDto.WEEK)
        }

    @Test
    fun `AC-15 an opened Week request is marked taken`() =
        runComposeUiTest {
            requests.open(OpenRequest.Week)

            showShell()
            waitForIdle()

            assertNull(requests.pending.value)
        }

    @Test
    fun `AC-15 with Week hidden the morning note opens the start view`() =
        runComposeUiTest {
            requests.open(OpenRequest.Week)

            showShell(ViewSettingsDto(startView = AppViewDto.TODAY, weekHidden = true))

            assertShows(AppViewDto.TODAY)
            onNodeWithText("content-WEEK").assertDoesNotExist()
        }
}
