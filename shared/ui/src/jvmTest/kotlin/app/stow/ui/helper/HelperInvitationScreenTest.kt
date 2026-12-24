package app.stow.ui.helper

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.AnswerOfferRequest
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_answer_unsure
import app.stow.ui.resources.helper_code_not_six
import app.stow.ui.resources.helper_code_try_later
import app.stow.ui.resources.helper_code_wrong
import app.stow.ui.resources.helper_invitation_helper_has_user
import app.stow.ui.resources.helper_invitation_not_valid
import app.stow.ui.resources.helper_invitation_own_helper
import app.stow.ui.resources.helper_invitation_sign_in
import app.stow.ui.resources.helper_invitation_user_has_helper
import app.stow.ui.resources.helper_state_not_connected
import app.stow.ui.resources.helper_state_waiting
import app.stow.ui.signin.SignInTags
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-9 (AC-7, AC-8, AC-9, AC-5, AC-44): the invitation's pages in the web app, over a fake server. The
 * logic is tested in `HelperInvitationTest` (`shared/client`).
 *
 * API (names chosen here), package `app.stow.ui.helper`:
 * - `HelperApp(session, links, plan, invitation: HelperInvitation, connection: HelperConnection, clock, zone)`. It
 *   calls `invitation.start`, as it does `plan.start`.
 * - `HelperPlanHolder.onShown()` while signed out calls `HelperSession.restore()`. `Main` calls it already when the
 *   page is shown again. The sign-in screen keeps its step when still nobody is signed in.
 * - `internal fun Permission.words(): StringResource` in `HelperWords.kt`, without arguments.
 * - [HelperTags] gains `INVITE_SIGN_IN` (the line on the sign-in screens), `INVITE_CODE` (the field), `INVITE_SEND`,
 *   `INVITE_ACCEPT`, `INVITE_OTHERS` (choose others), `INVITE_CLOSE`; `ASK_SEND` and `permission(p: Permission)`, a
 *   control that is on or off, are on the page for choosing, which [HelperConnectionScreenTest] shares.
 *   What is wrong is in [HelperTags.PROBLEM], why an invitation cannot be used in [HelperTags.STATE].
 * - Danish strings, texts for the owner to read, none with arguments: `helper_invitation_sign_in`,
 *   `helper_code_not_six`, `helper_code_wrong`, `helper_code_try_later`, `helper_answer_unsure`,
 *   `helper_invitation_not_valid`, `helper_invitation_own_helper`, `helper_invitation_user_has_helper`,
 *   `helper_invitation_helper_has_user`. `helper_state_not_connected` now says to open the invitation link.
 *
 * Readings: the invitation's pages lie in place of the six areas, with Sign out still there, also when a plan is
 * loaded; only an answer that may not have arrived gives way to a plan or to waiting. Each page has a
 * [HelperTags.HEADING] that takes the focus, but the code page's field takes it there.
 */
@OptIn(ExperimentalTestApi::class)
class HelperInvitationScreenTest {
    private val support = PermissionPreset.SUPPORT.permissions
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun invited(test: ConnectingPage.() -> Unit) =
        runComposeUiTest {
            ConnectingPage(this).apply {
                openInvitation()
                test()
            }
        }

    private fun ConnectingPage.sendCode(code: String) {
        await(HelperTags.INVITE_CODE)
        ui.onNodeWithTag(HelperTags.INVITE_CODE).performTextReplacement(code)
        ui.choose(HelperTags.INVITE_SEND)
    }

    private fun ConnectingPage.openOffer() {
        open()
        sendCode(ConnectingServer.CODE)
        await(HelperTags.INVITE_ACCEPT)
    }

    private fun ConnectingPage.answersSent() =
        server.changes(Routes.HELPER_ANSWER).map { StowJson.decodeFromString<AnswerOfferRequest>(it.body) }

    private fun ComposeUiTest.permission(permission: Permission) = onNodeWithTag(HelperTags.permission(permission))

    @Test
    fun `AC-7 an invitation opened signed out waits for a sign-in that may be in another tab`() =
        runComposeUiTest {
            ConnectingPage(this).run {
                server.signedIn = false
                open()
                await(SignInTags.EMAIL_FIELD)
                assertFalse(isShown(HelperTags.INVITE_SIGN_IN), "said without an invitation")

                openInvitation()
                awaitWords(HelperTags.INVITE_SIGN_IN, words(Res.string.helper_invitation_sign_in))
                assertFalse(isShown(HelperTags.INVITE_CODE))
                onNodeWithTag(SignInTags.EMAIL_FIELD).performTextInput("mette@example.org")
                onNodeWithTag(SignInTags.SEND_LINK).performClick()
                await(SignInTags.CHECK_MAIL_TEXT)
                assertTrue(isShown(HelperTags.INVITE_SIGN_IN), "not said while the helper looks for the mail")

                val before = server.lookUps.get()
                plan.onShown()
                awaitThat("the session is looked up again") { server.lookUps.get() > before }
                waitForIdle()
                assertTrue(isShown(SignInTags.CHECK_MAIL_TEXT), "still signed out, so the step stays")

                server.signedIn = true
                plan.onShown()
                awaitFocus(HelperTags.INVITE_CODE)
                sendCode(ConnectingServer.CODE)
                await(HelperTags.INVITE_ACCEPT)
            }
        }

    @Test
    fun `AC-7 each problem with the code is said and the user is not named before it is right`() =
        invited {
            open()
            awaitFocus(HelperTags.INVITE_CODE)
            assertTrue(ui.isShown(HelperTags.SIGN_OUT))

            sendCode("12")
            awaitWords(HelperTags.PROBLEM, words(Res.string.helper_code_not_six))
            sendCode("111111")
            awaitWords(HelperTags.PROBLEM, words(Res.string.helper_code_wrong))
            server.failing = true
            sendCode(ConnectingServer.CODE)
            awaitWords(HelperTags.PROBLEM, words(Res.string.helper_code_try_later))
            assertFalse("Sara" in ui.pageSays())

            server.failing = false
            sendCode(ConnectingServer.CODE)
            await(HelperTags.INVITE_ACCEPT)
            assertFalse(ui.isShown(HelperTags.PROBLEM))
        }

    @Test
    fun `AC-8 the offer names the user and says the offered permissions in plain words`() =
        invited {
            assertEquals(
                Permission.entries.size,
                Permission.entries
                    .map { words(it.words()) }
                    .toSet()
                    .size,
            )
            openOffer()

            awaitFocus(HelperTags.HEADING)
            ui.onNodeWithTag(HelperTags.HEADING).assert(isHeading)
            val said = ui.pageSays()
            assertTrue("Sara" in said, said)
            assertEquals(support, Permission.entries.filter { words(it.words()) in said }.toSet())
        }

    @Test
    fun `AC-8 accepting opens the helper view and is sent once`() =
        invited {
            openOffer()

            pressTwice(HelperTags.INVITE_ACCEPT)

            await(HelperTags.USER)
            assertFalse(ui.isShown(HelperTags.INVITE_ACCEPT))
            assertNull(answersSent().single().permissions)
        }

    @Test
    fun `AC-8 the helper can ask for other permissions but always sees the plan and then waits`() =
        invited {
            openOffer()
            ui.choose(HelperTags.INVITE_OTHERS)

            awaitFocus(HelperTags.HEADING)
            Permission.entries.forEach { ui.permission(it).run { if (it in support) assertIsOn() else assertIsOff() } }
            ui.choose(HelperTags.permission(Permission.SEE_PLAN))
            ui.permission(Permission.SEE_PLAN).assertIsOn()
            ui.choose(HelperTags.permission(Permission.MOVE_TASKS))
            ui.choose(HelperTags.permission(Permission.GET_ALERTS))
            pressTwice(HelperTags.ASK_SEND)

            awaitWords(HelperTags.STATE, words(Res.string.helper_state_waiting))
            val expected = support + Permission.MOVE_TASKS - Permission.GET_ALERTS
            assertEquals(expected, answersSent().single().permissions?.toSet())
        }

    @Test
    fun `AC-8 an answer that may not have arrived is said and gives way to the plan if it did`() =
        invited {
            openOffer()
            server.failing = true
            ui.choose(HelperTags.INVITE_ACCEPT)
            awaitWords(HelperTags.PROBLEM, words(Res.string.helper_answer_unsure))
            assertTrue(ui.isShown(HelperTags.INVITE_ACCEPT), "cannot be tried again")

            server.connection = ConnectingServer.SUPPORT
            plan.onShown()

            await(HelperTags.USER)
            assertFalse(ui.isShown(HelperTags.INVITE_ACCEPT))
        }

    @Test
    fun `AC-9 a refusal says what is in the way and can be put away`() {
        mapOf(
            ResultResponse.INVALID_INVITATION to Res.string.helper_invitation_not_valid,
            ResultResponse.OWN_HELPER to Res.string.helper_invitation_own_helper,
            ResultResponse.USER_HAS_HELPER to Res.string.helper_invitation_user_has_helper,
            ResultResponse.HELPER_HAS_USER to Res.string.helper_invitation_helper_has_user,
        ).forEach { (code, expected) ->
            invited {
                val helpsAlready = code == ResultResponse.HELPER_HAS_USER
                if (helpsAlready) server.connection = ConnectingServer.SUPPORT
                server.refusal = code
                open()
                awaitThat("the connection is known") { plan.connection.value != null }
                sendCode(ConnectingServer.CODE)

                await(HelperTags.INVITE_CLOSE)
                awaitWords(HelperTags.STATE, words(expected))
                awaitFocus(HelperTags.HEADING)
                assertFalse("Sara" in ui.pageSays(), code)

                ui.choose(HelperTags.INVITE_CLOSE)
                if (helpsAlready) {
                    await(HelperTags.USER)
                } else {
                    val notConnected = words(Res.string.helper_state_not_connected)
                    awaitWords(HelperTags.STATE, notConnected)
                    listOf("link", "invitation").forEach { assertTrue(it in notConnected.lowercase(), notConnected) }
                }
            }
        }
    }
}
