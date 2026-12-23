package app.stow.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Spec 006 T-5, the switch "Vis fremskridt for delopgaver" (AC-12): app-wide, on by default, in the view
 * settings, saved with the existing `UpdateViewSettings` (field `ViewSettingsDto.subtaskProgress`). The state
 * holder on the JVM over [FakeQueue]; the section as Compose UI tests.
 *
 * API expected (names chosen here), package `app.stow.ui.settings`:
 * - `ViewSettingsFlow.setSubtaskProgress(on: Boolean)` (suspend): sends one `UpdateViewSettings` with the whole
 *   settings and `subtaskProgress` set, like the other switches; a value it already has sends nothing.
 * - `ViewSettingsActions.subtaskProgress(on: Boolean)`: the switch's tap (wired in `SettingsRoot`).
 * - `SettingsTags.SUBTASK_PROGRESS`: the switch row in `ViewSettingsSection` (toggleable, text and on state on
 *   one node, like `SettingsTags.CALENDAR`), with the Danish words "Vis fremskridt for delopgaver" (Compose
 *   resource `settings_subtask_progress`).
 *
 * Reading chosen: the switch is app-wide, so it is shown once, whichever view's details are listed.
 */
@OptIn(ExperimentalTestApi::class)
class SubtaskProgressSettingTest {
    private lateinit var queue: FakeQueue

    private fun flowOver(settings: ViewSettingsDto?): ViewSettingsFlow {
        queue = FakeQueue(NextFixtures.copyOf().copy(viewSettings = settings)) { at(12) }
        return ViewSettingsFlow(queue.plan, queue::enqueue)
    }

    private fun sent(): List<ViewSettingsDto> = queue.enqueued.map { (it as Action.UpdateViewSettings).settings }

    // The state holder

    @Test
    fun `AC-12 the progress setting is on by default`() {
        val flow = flowOver(null)

        assertTrue(flow.state.value.settings.subtaskProgress)
    }

    @Test
    fun `AC-12 turning progress off sends UpdateViewSettings with the whole settings`() =
        runBlocking<Unit> {
            val synced = ViewSettingsDto(calendarOn = false, startView = AppViewDto.TODAY)
            val flow = flowOver(synced)

            flow.setSubtaskProgress(false)

            assertEquals(listOf(synced.copy(subtaskProgress = false)), sent())
            assertFalse(flow.state.value.settings.subtaskProgress)
        }

    @Test
    fun `AC-12 turning progress back on sends it on`() =
        runBlocking<Unit> {
            val flow = flowOver(ViewSettingsDto(subtaskProgress = false))

            flow.setSubtaskProgress(true)

            assertEquals(listOf(ViewSettingsDto(subtaskProgress = true)), sent())
        }

    @Test
    fun `AC-12 setting progress to the value it has sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setSubtaskProgress(true)

            assertEquals(emptyList(), queue.enqueued)
        }

    // The section

    private val taps = mutableListOf<String>()

    private val actions =
        object : ViewSettingsActions by NoViewActions {
            override fun subtaskProgress(on: Boolean) {
                taps += "subtask progress $on"
            }
        }

    private fun ComposeUiTest.show(
        settings: ViewSettingsDto = ViewSettingsDto(),
        detailsView: AppViewDto = AppViewDto.NEXT,
    ) = setContent { ViewSettingsSection(ViewSettingsState(settings, detailsView), actions) }

    @Test
    fun `AC-12 the view settings have the switch Vis fremskridt for delopgaver`() =
        runComposeUiTest {
            show()

            val shown = onNodeWithTag(SettingsTags.SUBTASK_PROGRESS).performScrollTo().shownText()
            assertEquals("Vis fremskridt for delopgaver", shown)
        }

    @Test
    fun `AC-12 the switch is on by default and off when the setting is off`() =
        runComposeUiTest {
            var settings by mutableStateOf(ViewSettingsDto())
            setContent { ViewSettingsSection(ViewSettingsState(settings), actions) }

            onNodeWithTag(SettingsTags.SUBTASK_PROGRESS).performScrollTo().assertIsOn()
            settings = ViewSettingsDto(subtaskProgress = false)
            onNodeWithTag(SettingsTags.SUBTASK_PROGRESS).performScrollTo().assertIsOff()
        }

    @Test
    fun `AC-12 tapping the switch reports it off`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.SUBTASK_PROGRESS).performScrollTo().performClick()

            assertEquals(listOf("subtask progress false"), taps)
        }

    @Test
    fun `AC-12 the switch is app-wide and shown whichever view's details are listed`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.WEEK)

            onNodeWithTag(SettingsTags.SUBTASK_PROGRESS).performScrollTo().assertIsOn()
        }
}

/** [ViewSettingsActions] that do nothing, for tests that override only what they check. */
private val NoViewActions: ViewSettingsActions = noActions()
