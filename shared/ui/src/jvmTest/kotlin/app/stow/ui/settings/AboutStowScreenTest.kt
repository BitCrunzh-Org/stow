package app.stow.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_about
import app.stow.ui.resources.settings_pictogram_credit
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-39 the "Om Stow" line of the settings (spec 003 AC-52 "Settings has an Om Stow line that credits the
 * pictograms"; ADR-0016 "the settings screen has an Om Stow line ... with a link"), as Compose UI tests on the JVM.
 *
 * API assumed (names chosen here), package `app.stow.ui.settings`:
 * - `SettingsTags.ABOUT`: the "Om Stow" line on the account page (`SettingsPage.ACCOUNT`, after Sign out), showing
 *   `settings_about` and `settings_pictogram_credit` (see `PictogramCreditTest`). Tapping it opens the licence,
 *   https://creativecommons.org/licenses/by-sa/4.0/, through Compose's `LocalUriHandler`.
 */
@OptIn(ExperimentalTestApi::class)
class AboutStowScreenTest {
    private val opened = mutableListOf<String>()

    private val uriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.showAccountPage() {
        setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                SettingsScreen(
                    views = ViewSettingsState(),
                    viewActions = noActions<ViewSettingsActions>(),
                    planSettings = PlanSettingsState(settings = PlanSettingsFixtures.SETTINGS),
                    planActions = RecordingPlanActions(),
                    onClose = {},
                    account = AccountState(),
                    accountActions = NoAccountActions,
                    reminders = ReminderSettingsState(),
                    reminderActions = RecordingReminderActions(),
                )
            }
        }
        onNodeWithTag(SettingsTags.page(SettingsPage.ACCOUNT)).performClick()
    }

    /** What the line shows and what the screen reader reads for it. */
    private fun ComposeUiTest.aboutWords(): String {
        val line = onNodeWithTag(SettingsTags.ABOUT).performScrollTo()
        return line.shownText() + " " + line.screenReaderLabel()
    }

    @Test
    fun `AC-52 settings have an Om Stow line`() =
        runComposeUiTest {
            showAccountPage()

            val words = aboutWords()
            assertTrue(text(Res.string.settings_about) in words, words)
        }

    @Test
    fun `AC-52 the Om Stow line credits the pictograms`() =
        runComposeUiTest {
            showAccountPage()

            val words = aboutWords()
            assertTrue(text(Res.string.settings_pictogram_credit) in words, words)
        }

    @Test
    fun `AC-52 the credit links to the pictogram licence`() =
        runComposeUiTest {
            showAccountPage()

            onNodeWithTag(SettingsTags.ABOUT).performScrollTo().performClick()

            assertEquals(listOf("https://creativecommons.org/licenses/by-sa/4.0/"), opened)
        }
}
