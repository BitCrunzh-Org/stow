package app.stow.ui.settings

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AppViewDto
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_close
import app.stow.ui.resources.settings_title
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-27 the settings area the shell's settings button opens (spec 003 AC-21, AC-35, AC-43), as Compose UI
 * tests on the JVM target (CI only). T-28 adds plan settings and the account as further sections of the same
 * screen, next to the view settings section.
 *
 * API (plan 003 `shared/ui` `settings`; names chosen by these tests), package `app.stow.ui.settings`:
 * - `@Composable fun SettingsScreen(views: ViewSettingsState, viewActions: ViewSettingsActions,
 *    planSettings: PlanSettingsState, planActions: PlanSettingsActions, onClose: () -> Unit)`: a heading, a
 *   close button with only an icon, and the [ViewSettingsSection] on the page it opens on (T-28 added the plan
 *   settings parameters and pages, see `PlanSettingsScreenTest`)
 * - `SettingsTags.TITLE` (the heading) and `SettingsTags.CLOSE` (the close button)
 * - Danish strings `settings_title` ("Indstillinger") and `settings_close` ("Luk indstillinger", the close
 *   button's screen reader label)
 */
@OptIn(ExperimentalTestApi::class)
class SettingsScreenTest {
    private var closed = 0

    private val noActions =
        object : ViewSettingsActions {
            override fun startView(view: AppViewDto) = Unit

            override fun shown(
                view: AppViewDto,
                shown: Boolean,
            ) = Unit

            override fun calendar(on: Boolean) = Unit

            override fun detailsOf(view: AppViewDto) = Unit

            override fun subtaskProgress(on: Boolean) = Unit

            override fun detail(
                view: AppViewDto,
                detail: ViewDetail,
                on: Boolean,
            ) = Unit
        }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.show() =
        setContent {
            SettingsScreen(
                views = ViewSettingsState(),
                viewActions = noActions,
                planSettings = PlanSettingsState(settings = PlanSettingsFixtures.SETTINGS),
                planActions = RecordingPlanActions(),
                onClose = { closed++ },
                account = AccountState(),
                accountActions = NoAccountActions,
                reminders = ReminderSettingsState(),
                reminderActions = RecordingReminderActions(),
            )
        }

    @Test
    fun `AC-21 settings show their heading from resources`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.settings_title), onNodeWithTag(SettingsTags.TITLE).shownText())
        }

    @Test
    fun `AC-35 settings hold the view settings`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.startView(AppViewDto.NEXT)).performScrollTo().assertExists()
            onNodeWithTag(SettingsTags.CALENDAR).performScrollTo().assertExists()
            onNodeWithTag(SettingsTags.PREVIEW).performScrollTo().assertExists()
        }

    @Test
    fun `AC-43 the close button has a Danish label for the screen reader`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.settings_close), onNodeWithTag(SettingsTags.CLOSE).screenReaderLabel())
        }

    @Test
    fun `AC-21 the close button closes the settings`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.CLOSE).performClick()

            assertEquals(1, closed)
        }
}
