package app.stow.client.helper

import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.helper.AnswerOfferRequest
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.OpenInvitationRequest
import app.stow.client.auth.ALEX
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.helper.ConnectingServer.Companion.MORE
import app.stow.client.helper.ConnectingServer.Companion.OFFER
import app.stow.domain.helper.Permission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 005 T-9 (AC-5, AC-7 to AC-9, AC-45): an invitation from its link to the answer, in memory only.
 *
 * API chosen here, package `app.stow.client.helper`:
 * - `class HelperInvitation(api: HelperApi, session: HelperSession, plan: HelperPlanHolder)` with
 *   `val state: StateFlow<InvitationState>`, `fun start(scope): Job` (follows the session), `fun open(token)`,
 *   `fun close()`, `suspend fun enterCode(code: String)`, `suspend fun accept()` and
 *   `suspend fun ask(permissions: Set<Permission>)`
 * - `sealed interface InvitationState { None; EnterCode(problem: CodeProblem?);
 *   Offer(nickname, permissions: Set<Permission>, unanswered: Boolean); Closed(reason: InvitationRefusal) }`
 * - `enum CodeProblem { NOT_SIX_DIGITS, WRONG_CODE, TRY_LATER }` and
 *   `enum InvitationRefusal { NOT_VALID, OWN_HELPER, USER_HAS_HELPER, HELPER_HAS_USER }`
 *
 * Readings: the token lives as long as the page. A sign-in link pasted here, or a sign-in in another tab, goes on
 * with it; a sign-in link that opens a new page finds no invitation, so the helper opens that link again. Signing
 * out drops it. After an answer the state is `None` and the plan holder says how it is.
 */
class HelperInvitationTest {
    private val offered = InvitationState.Offer(OFFER.nickname, OFFER.permissions.toSet(), unanswered = false)

    private val ConnectingPage.state get() = invitation.state.value

    private suspend fun ConnectingPage.openInvitation() {
        open(ConnectionState.NONE)
        invitation.open(INVITATION_TOKEN)
    }

    private suspend fun ConnectingPage.openOffer() {
        openInvitation()
        invitation.enterCode(CODE)
        assertEquals<InvitationState>(offered, state)
    }

    @Test
    fun `AC-7 an invitation opened before signing in is there after it and nothing is asked before the code`() {
        val signIns: List<suspend HelperSession.() -> Unit> = listOf({ redeem(LINK_TOKEN, "Kim") }, { restore() })
        signIns.forEach { signIn ->
            connectingPage {
                base.connection = HelperPlanFixtures.connection(ConnectionState.NONE)
                invitation.open(INVITATION_TOKEN)
                start()
                invitation.enterCode(CODE)
                assertEquals<InvitationState>(InvitationState.EnterCode(null), state)

                session.signIn()
                test.runCurrent()

                assertEquals<InvitationState>(InvitationState.EnterCode(null), state)
                assertTrue(server.sent.isEmpty())
                invitation.enterCode(CODE)
                assertEquals<InvitationState>(offered, state)
            }
        }
    }

    @Test
    fun `AC-7 a page newly opened by a sign-in link has no invitation until its link is opened again`() =
        connectingPage {
            base.connection = HelperPlanFixtures.connection(ConnectionState.NONE)
            start()
            session.redeem(LINK_TOKEN)
            test.runCurrent()
            assertEquals<InvitationState>(InvitationState.None, state)
            assertEquals<HelperPlanState>(HelperPlanState.NotConnected(waiting = false), plan.state.value)

            invitation.open(INVITATION_TOKEN)

            assertEquals<InvitationState>(InvitationState.EnterCode(null), state)
        }

    @Test
    fun `AC-45 the right code shows the offer and the token is only in the body to our own server`() =
        connectingPage {
            openInvitation()
            server.loseAnswer = true
            invitation.enterCode(CODE)
            assertEquals<InvitationState>(InvitationState.EnterCode(CodeProblem.TRY_LATER), state)
            assertFalse(INVITATION_TOKEN in "$state $invitation" || CODE in "$state $invitation")

            invitation.enterCode(" 048 213 ")

            assertEquals<InvitationState>(offered, state)
            val request = server.sent.last()
            assertEquals("https://stow.example.org${Routes.HELPER_INVITATION}", request.url.toString())
            val body = server.body<OpenInvitationRequest>()
            assertEquals(INVITATION_TOKEN to CODE, body.token to body.code)
        }

    @Test
    fun `AC-7 a wrong code can be typed again and the fifth ends the invitation`() =
        connectingPage {
            openInvitation()
            listOf("", "12345", "1234567", "12a456").forEach {
                invitation.enterCode(it)
                assertEquals<InvitationState>(InvitationState.EnterCode(CodeProblem.NOT_SIX_DIGITS), state, it)
            }
            assertTrue(server.sent.isEmpty(), "a slip of the finger is no try")

            repeat(4) {
                invitation.enterCode("111111")
                assertEquals<InvitationState>(InvitationState.EnterCode(CodeProblem.WRONG_CODE), state)
            }
            invitation.enterCode("111111")

            assertEquals<InvitationState>(InvitationState.Closed(InvitationRefusal.NOT_VALID), state)
            invitation.close()
            assertEquals<InvitationState>(InvitationState.None, state)
        }

    @Test
    fun `AC-9 a refusal says what is in the way at the code and at the answer`() {
        mapOf(
            ResultResponse.OWN_HELPER to InvitationRefusal.OWN_HELPER,
            ResultResponse.USER_HAS_HELPER to InvitationRefusal.USER_HAS_HELPER,
            ResultResponse.HELPER_HAS_USER to InvitationRefusal.HELPER_HAS_USER,
        ).forEach { (code, reason) ->
            connectingPage {
                openInvitation()
                server.refusal = code
                invitation.enterCode(CODE)
                assertEquals<InvitationState>(InvitationState.Closed(reason), state)

                server.refusal = null
                invitation.open(INVITATION_TOKEN)
                invitation.enterCode(CODE)
                server.refusal = code
                invitation.accept()
                assertEquals<InvitationState>(InvitationState.Closed(reason), state)
            }
        }
    }

    @Test
    fun `AC-15 a paused helper who opens an invitation is told only of the pause`() =
        connectingPage {
            open(ConnectionState.CONNECTED)
            invitation.open(INVITATION_TOKEN)
            server.pausedUntil = HelperPlanFixtures.TOMORROW

            invitation.enterCode(CODE)
            test.runCurrent()

            assertEquals<InvitationState>(InvitationState.None, state)
            assertEquals<HelperPlanState>(HelperPlanState.Paused(HelperPlanFixtures.TOMORROW), plan.state.value)
        }

    @Test
    fun `AC-8 accepting connects and the plan comes at once with no word of no connection`() {
        val answers: List<suspend HelperInvitation.() -> Unit> =
            listOf({ accept() }, { ask(OFFER.permissions.toSet()) })
        answers.forEach { sayYes ->
            connectingPage {
                openOffer()
                base.offline = true
                invitation.sayYes()
                assertEquals<InvitationState>(offered.copy(unanswered = true), state)
                base.offline = false
                val slowPlan = CompletableDeferred<Unit>().also { base.planGate = it }

                invitation.sayYes()

                assertEquals<InvitationState>(InvitationState.None, state)
                assertNotEquals<HelperPlanState>(HelperPlanState.NotConnected(waiting = false), plan.state.value)
                slowPlan.complete(Unit)
                test.runCurrent()
                assertEquals(AnswerOfferRequest(OFFER.invitationId, permissions = null), server.body())
                assertIs<HelperPlanState.Shown>(plan.state.value)
            }
        }
    }

    @Test
    fun `AC-8 asking for another set always has the plan in it and waits until the user has answered`() =
        connectingPage {
            openOffer()

            invitation.ask(MORE - Permission.SEE_PLAN)
            test.runCurrent()

            assertEquals(MORE, server.body<AnswerOfferRequest>().permissions?.toSet())
            assertEquals<InvitationState>(InvitationState.None, state)
            assertEquals<HelperPlanState>(HelperPlanState.NotConnected(waiting = true), plan.state.value)
            assertEquals("Sara", plan.connection.value?.nickname)

            base.connection = HelperPlanFixtures.connection(ConnectionState.CONNECTED)
            pass(1.minutes)
            assertIs<HelperPlanState.Shown>(plan.state.value)
        }

    @Test
    fun `AC-8 an accept whose answer is lost still ends in the plan and not in an invitation that is used`() =
        connectingPage {
            openOffer()
            server.loseAnswer = true

            invitation.accept()
            test.runCurrent()
            if (state != InvitationState.None) invitation.accept()
            test.runCurrent()

            assertEquals<InvitationState>(InvitationState.None, state)
            assertIs<HelperPlanState.Shown>(plan.state.value)
        }

    @Test
    fun `AC-7 a double tap sends one code and one answer`() =
        connectingPage {
            openInvitation()
            val taps: List<suspend () -> Unit> = listOf({ invitation.enterCode("111111") }, { invitation.accept() })
            taps.forEachIndexed { index, tap ->
                val slow = CompletableDeferred<Unit>().also { server.gate = it }
                repeat(2) { test.launch { tap() } }
                test.runCurrent()
                slow.complete(Unit)
                test.runCurrent()
                assertEquals(index * 2 + 1, server.sent.size)
                if (index == 0) invitation.enterCode(CODE)
            }
        }

    @Test
    fun `AC-7 a late answer about an older link does not touch the newer one`() =
        connectingPage {
            openInvitation()
            val slow = CompletableDeferred<Unit>().also { server.gate = it }
            test.launch { invitation.enterCode(CODE) }
            test.runCurrent()

            invitation.open(LINK_TOKEN)
            slow.complete(Unit)
            test.runCurrent()

            assertEquals<InvitationState>(InvitationState.EnterCode(null), state)
            invitation.enterCode(CODE)
            assertEquals(LINK_TOKEN, server.body<OpenInvitationRequest>().token)
        }

    @Test
    fun `AC-5 an offer goes when the account changes and an answer tapped meanwhile is never sent`() {
        val changes: List<suspend HelperSession.() -> Unit> = listOf({ signOut() }, { redeem(LINK_TOKEN) })
        changes.forEach { change ->
            connectingPage {
                openOffer()
                base.account = ALEX
                val slow = CompletableDeferred<Unit>().also { base.authGate = it }
                test.launch { session.change() }
                test.runCurrent()
                test.launch { invitation.accept() }
                test.runCurrent()
                slow.complete(Unit)
                test.runCurrent()

                assertEquals<InvitationState>(InvitationState.None, state)
                assertEquals(1, server.sent.size, "only the code was sent")
                assertFalse(base.crossedAuth)
            }
        }
    }
}
