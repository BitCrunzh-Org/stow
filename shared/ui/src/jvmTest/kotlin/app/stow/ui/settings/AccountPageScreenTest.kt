package app.stow.ui.settings

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AccountDto
import app.stow.api.AppViewDto
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_account_invalid_nickname
import app.stow.ui.resources.settings_account_offline
import app.stow.ui.resources.settings_sign_out
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-28 part 2 the account page of the settings (spec 003 AC-41 "the account (AC-10) and Sign out (AC-9)") as
 * Compose UI tests on the JVM target (CI only). The screen is stateless: it shows an `AccountState` (see
 * [AccountFlowTest]) and reports taps to `AccountActions`.
 *
 * API (names chosen by these tests), package `app.stow.ui.settings`:
 * - `SettingsScreen` gets two more parameters after `onClose`: `account: AccountState`,
 *   `accountActions: AccountActions`
 * - `SettingsPage.ACCOUNT`, the last page, with a tab label
 * - `interface AccountActions { fun changeNickname(nickname: String); fun signOut() }`
 * - in `SettingsTags`: `ACCOUNT_EMAIL` (text showing the email), `ACCOUNT_NICKNAME` (a text field holding the
 *   nickname), `ACCOUNT_SAVE` (sends the field's text), `SIGN_OUT` (a button, shown also when the account could
 *   not be fetched, since signing out works offline); the problem shows under `PROBLEM`
 * - Danish strings `settings_page_account` ("Konto"), `settings_account_nickname` ("Kaldenavn"),
 *   `settings_account_save` ("Gem kaldenavn"), `settings_sign_out` ("Log ud"), `settings_account_offline`
 *   ("Kontoen kan ikke hentes eller ændres uden net. Prøv igen senere."), `settings_account_invalid_nickname`
 *   ("Kaldenavnet skal have 1 til 40 tegn.")
 */
@OptIn(ExperimentalTestApi::class)
class AccountPageScreenTest {
    private val kim = AccountDto(email = "kim@example.org", nickname = "Kim")
    private val nicknames = mutableListOf<String>()
    private var signOuts = 0

    private val accountActions =
        object : AccountActions {
            override fun changeNickname(nickname: String) {
                nicknames += nickname
            }

            override fun signOut() {
                signOuts++
            }
        }

    private val noViewActions =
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

    private fun ComposeUiTest.show(account: AccountState) {
        setContent {
            SettingsScreen(
                views = ViewSettingsState(),
                viewActions = noViewActions,
                planSettings = PlanSettingsState(settings = PlanSettingsFixtures.SETTINGS),
                planActions = RecordingPlanActions(),
                onClose = {},
                account = account,
                accountActions = accountActions,
                reminders = ReminderSettingsState(),
                reminderActions = RecordingReminderActions(),
            )
        }
        onNodeWithTag(SettingsTags.page(SettingsPage.ACCOUNT)).performScrollTo().performClick()
    }

    @Test
    fun `AC-41 the account page shows the email and the nickname`() =
        runComposeUiTest {
            show(AccountState(account = kim))

            onNodeWithTag(SettingsTags.ACCOUNT_EMAIL).performScrollTo().assertTextContains("kim@example.org")
            onNodeWithTag(SettingsTags.ACCOUNT_NICKNAME).performScrollTo().assertTextContains("Kim")
        }

    @Test
    fun `AC-10 saving reports the new nickname`() =
        runComposeUiTest {
            show(AccountState(account = kim))

            onNodeWithTag(SettingsTags.ACCOUNT_NICKNAME).performScrollTo().performTextClearance()
            onNodeWithTag(SettingsTags.ACCOUNT_NICKNAME).performTextInput("Kim B")
            onNodeWithTag(SettingsTags.ACCOUNT_SAVE).performScrollTo().performClick()

            assertEquals(listOf("Kim B"), nicknames)
        }

    @Test
    fun `AC-10 says the account needs network when offline`() =
        runComposeUiTest {
            show(AccountState(account = null, problem = AccountProblem.OFFLINE))

            val shown = onNodeWithTag(SettingsTags.PROBLEM).performScrollTo().shownText()
            assertEquals(text(Res.string.settings_account_offline), shown)
        }

    @Test
    fun `AC-10 says when the nickname is not allowed`() =
        runComposeUiTest {
            show(AccountState(account = kim, problem = AccountProblem.INVALID_NICKNAME))

            val shown = onNodeWithTag(SettingsTags.PROBLEM).performScrollTo().shownText()
            assertEquals(text(Res.string.settings_account_invalid_nickname), shown)
        }

    @Test
    fun `AC-9 the Sign out button reports sign out`() =
        runComposeUiTest {
            show(AccountState(account = kim))

            val button = onNodeWithTag(SettingsTags.SIGN_OUT).performScrollTo()
            assertEquals(text(Res.string.settings_sign_out), button.shownText())
            button.performClick()

            assertEquals(1, signOuts)
        }

    @Test
    fun `AC-9 Sign out is there when the account could not be fetched`() =
        runComposeUiTest {
            show(AccountState(account = null, problem = AccountProblem.OFFLINE))

            onNodeWithTag(SettingsTags.SIGN_OUT).performScrollTo().performClick()

            assertEquals(1, signOuts)
        }
}

/** [AccountActions] that do nothing, for settings tests about other pages. */
object NoAccountActions : AccountActions {
    override fun changeNickname(nickname: String) = Unit

    override fun signOut() = Unit
}
