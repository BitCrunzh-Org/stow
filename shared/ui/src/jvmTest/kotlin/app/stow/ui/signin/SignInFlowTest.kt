package app.stow.ui.signin

import app.stow.api.AccountDto
import app.stow.client.auth.LinkResult
import app.stow.client.auth.RedeemResult
import app.stow.ui.OpenedLinks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-19 sign-in flow (AC-5, AC-6, AC-7): the state holder behind the email,
 * check-mail, paste-link and nickname screens, tested with fake answers from
 * the session instead of a server.
 *
 * API (plan 003 `shared/ui` `signin`; names chosen by these tests), package `app.stow.ui.signin`:
 * - `enum class SignInStep { EMAIL, CHECK_MAIL, NICKNAME, LINK_EXPIRED }`
 * - `enum class SignInProblem { INVALID_ADDRESS, TOO_MANY_TRIES, TRY_LATER, NOT_A_LINK, INVALID_NICKNAME }`
 * - `data class SignInState(step: SignInStep = EMAIL, problem: SignInProblem? = null, signedIn: Boolean = false)`
 *   (it holds neither the address nor the token, so nothing shown depends on them)
 * - `class SignInFlow(requestLink: suspend (String) -> LinkResult,
 *    redeem: suspend (String, String?) -> RedeemResult, isSignedIn: () -> Boolean)`
 *   wired as `SignInFlow(session::requestLink, session::redeem) { session.state.value == SIGNED_IN }`, with
 *   `val state: StateFlow<SignInState>` and
 *   `suspend fun sendLink(email)`, `fun haveLink()` (to the paste field without asking for a mail),
 *   `suspend fun paste(text)`, `suspend fun sendNickname(nickname)`, `fun askForNewLink()` (back to
 *   the email step), `suspend fun redeemOpened(links: OpenedLinks)` (redeems the opened link's token
 *   and hands it back with `links.taken`).
 *
 * Readings: a blank address and a nickname that is blank or longer than 40
 * characters are not sent; they get the wrong-address / invalid-nickname
 * sentence. A failed or missing answer to redeeming keeps the step and shows
 * "try again later". "Send a new one" goes back to the email step.
 */
class SignInFlowTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE"
    private val kim = AccountDto(email = "kim@example.org", nickname = "Kim")

    private val linkAsks = mutableListOf<String>()
    private val redeems = mutableListOf<Pair<String, String?>>()
    private var linkAnswer = LinkResult.SENT
    private val redeemAnswers = ArrayDeque<RedeemResult>()
    private var signedIn = false

    private val flow =
        SignInFlow(
            requestLink = { email ->
                linkAsks += email
                linkAnswer
            },
            redeem = { t, nickname ->
                redeems += t to nickname
                redeemAnswers.removeFirstOrNull() ?: RedeemResult.SignedIn(kim)
            },
            isSignedIn = { signedIn },
        )

    private fun answers(vararg results: RedeemResult) = redeemAnswers.addAll(results)

    private fun state() = flow.state.value

    @Test
    fun `AC-5 the sign-in flow starts on the email step without a problem`() {
        assertEquals(SignInStep.EMAIL, state().step)
        assertNull(state().problem)
    }

    @Test
    fun `AC-5 a sent link leads to the check-mail step`() =
        runBlocking {
            flow.sendLink("kim@example.org")

            assertEquals(listOf("kim@example.org"), linkAsks)
            assertEquals(SignInState(step = SignInStep.CHECK_MAIL), state())
        }

    @Test
    fun `AC-5 the check-mail state is the same for every address`() =
        runBlocking {
            val other = SignInFlow({ LinkResult.SENT }, { _, _ -> RedeemResult.Unavailable }, { false })

            flow.sendLink("kim@example.org")
            other.sendLink("nobody-has-this@example.org")

            assertEquals(state(), other.state.value)
        }

    @Test
    fun `AC-5 a wrong address stays on the email step with the wrong-address problem`() =
        runBlocking {
            linkAnswer = LinkResult.INVALID_ADDRESS
            flow.sendLink("kim@")

            assertEquals(SignInState(step = SignInStep.EMAIL, problem = SignInProblem.INVALID_ADDRESS), state())
        }

    @Test
    fun `AC-5 too many tries stays on the email step with the too-many-tries problem`() =
        runBlocking {
            linkAnswer = LinkResult.TOO_MANY_TRIES
            flow.sendLink("kim@example.org")

            assertEquals(SignInState(step = SignInStep.EMAIL, problem = SignInProblem.TOO_MANY_TRIES), state())
        }

    @Test
    fun `AC-5 a server that cannot send now stays on the email step with try-again-later`() =
        runBlocking {
            linkAnswer = LinkResult.TRY_LATER
            flow.sendLink("kim@example.org")

            assertEquals(SignInState(step = SignInStep.EMAIL, problem = SignInProblem.TRY_LATER), state())
        }

    @Test
    fun `AC-5 a blank address is not sent and gets the wrong-address problem`() =
        runBlocking {
            flow.sendLink("   ")

            assertTrue(linkAsks.isEmpty())
            assertEquals(SignInProblem.INVALID_ADDRESS, state().problem)
        }

    @Test
    fun `AC-6 the paste field can be reached without asking for a new mail`() {
        flow.haveLink()

        assertEquals(SignInStep.CHECK_MAIL, state().step)
    }

    @Test
    fun `AC-6 a pasted sign-in link is redeemed with its token`() =
        runBlocking {
            flow.haveLink()
            flow.paste("  https://stow.example.org/sign-in?token=$token \n")

            assertEquals(listOf<Pair<String, String?>>(token to null), redeems)
            assertTrue(state().signedIn)
        }

    @Test
    fun `AC-6 a pasted bare token is redeemed`() =
        runBlocking {
            flow.haveLink()
            flow.paste(token)

            assertEquals(listOf<Pair<String, String?>>(token to null), redeems)
            assertTrue(state().signedIn)
        }

    @Test
    fun `AC-6 pasted text without a link or token is not sent and gets the not-a-link problem`() =
        runBlocking {
            flow.haveLink()
            flow.paste("hej")

            assertTrue(redeems.isEmpty())
            assertEquals(SignInState(step = SignInStep.CHECK_MAIL, problem = SignInProblem.NOT_A_LINK), state())
        }

    @Test
    fun `AC-6 nickname required asks for a nickname`() =
        runBlocking {
            answers(RedeemResult.NicknameRequired)
            flow.paste(token)

            assertEquals(SignInState(step = SignInStep.NICKNAME), state())
        }

    @Test
    fun `AC-6 the nickname is sent with the same token again`() =
        runBlocking {
            answers(RedeemResult.NicknameRequired, RedeemResult.SignedIn(kim))
            flow.paste(token)
            flow.sendNickname("Kim")

            assertEquals(listOf(token to null, token to "Kim"), redeems)
            assertTrue(state().signedIn)
        }

    @Test
    fun `AC-6 an invalid nickname asks again`() =
        runBlocking {
            answers(RedeemResult.NicknameRequired, RedeemResult.InvalidNickname)
            flow.paste(token)
            flow.sendNickname("Kim")

            assertEquals(SignInState(step = SignInStep.NICKNAME, problem = SignInProblem.INVALID_NICKNAME), state())
        }

    @Test
    fun `AC-6 a nickname of 40 characters is sent`() =
        runBlocking {
            answers(RedeemResult.NicknameRequired, RedeemResult.SignedIn(kim))
            flow.paste(token)
            flow.sendNickname("k".repeat(40))

            assertEquals(token to "k".repeat(40), redeems.last())
        }

    @Test
    fun `AC-6 a nickname over 40 characters is not sent and is asked again`() =
        runBlocking {
            answers(RedeemResult.NicknameRequired)
            flow.paste(token)
            flow.sendNickname("k".repeat(41))

            assertEquals(1, redeems.size)
            assertEquals(SignInState(step = SignInStep.NICKNAME, problem = SignInProblem.INVALID_NICKNAME), state())
        }

    @Test
    fun `AC-6 a blank nickname is not sent and is asked again`() =
        runBlocking {
            answers(RedeemResult.NicknameRequired)
            flow.paste(token)
            flow.sendNickname("  ")

            assertEquals(1, redeems.size)
            assertEquals(SignInProblem.INVALID_NICKNAME, state().problem)
        }

    @Test
    fun `AC-6 an expired or used link leads to the link-expired step`() =
        runBlocking {
            answers(RedeemResult.LinkExpired)
            flow.paste(token)

            assertEquals(SignInState(step = SignInStep.LINK_EXPIRED), state())
        }

    @Test
    fun `AC-6 asking for a new link after an expired one goes back to the email step`() =
        runBlocking {
            answers(RedeemResult.LinkExpired)
            flow.paste(token)
            flow.askForNewLink()

            assertEquals(SignInState(step = SignInStep.EMAIL), state())
        }

    @Test
    fun `AC-6 no answer while redeeming keeps the step and says try again later`() =
        runBlocking {
            answers(RedeemResult.Unavailable)
            flow.haveLink()
            flow.paste(token)

            assertEquals(SignInState(step = SignInStep.CHECK_MAIL, problem = SignInProblem.TRY_LATER), state())
        }

    @Test
    fun `AC-7 an opened sign-in link is redeemed and handed back`() =
        runBlocking {
            val links = OpenedLinks()
            links.open("https://stow.example.org/sign-in?token=$token")

            flow.redeemOpened(links)

            assertEquals(listOf<Pair<String, String?>>(token to null), redeems)
            assertTrue(state().signedIn)
            assertNull(links.token.value)
        }

    @Test
    fun `AC-7 an opened link for a new account asks for a nickname`() =
        runBlocking {
            answers(RedeemResult.NicknameRequired)
            val links = OpenedLinks()
            links.open("https://stow.example.org/sign-in?token=$token")

            flow.redeemOpened(links)

            assertEquals(SignInStep.NICKNAME, state().step)
        }

    @Test
    fun `AC-7 an opened link that has expired while signed out leads to the link-expired step`() =
        runBlocking {
            answers(RedeemResult.LinkExpired)
            val links = OpenedLinks()
            links.open("https://stow.example.org/sign-in?token=$token")

            flow.redeemOpened(links)

            assertEquals(SignInStep.LINK_EXPIRED, state().step)
        }

    @Test
    fun `AC-7 a used link opened again while signed in shows no error`() =
        runBlocking {
            // The phone re-delivers the old link when the app is reopened from recents (PR 108 review).
            signedIn = true
            answers(RedeemResult.LinkExpired)
            val links = OpenedLinks()
            links.open("https://stow.example.org/sign-in?token=$token")

            flow.redeemOpened(links)

            assertNotEquals(SignInStep.LINK_EXPIRED, state().step)
            assertNull(state().problem)
            assertNull(links.token.value)
        }

    @Test
    fun `AC-7 nothing is redeemed when no link was opened`() =
        runBlocking {
            flow.redeemOpened(OpenedLinks())

            assertTrue(redeems.isEmpty())
            assertEquals(SignInState(), state())
        }

    // Carry-over from the PR 111 review: a second tap while the first request is still waiting for the
    // server sends nothing more.

    @Test
    fun `AC-5 tapping send link twice while the first is waiting sends one request`() =
        runBlocking<Unit> {
            val answer = CompletableDeferred<LinkResult>()
            val asks = mutableListOf<String>()
            val ask: suspend (String) -> LinkResult = { email ->
                asks += email
                answer.await()
            }
            val slow = SignInFlow(ask, { _, _ -> RedeemResult.Unavailable }, { false })

            val first = launch(start = CoroutineStart.UNDISPATCHED) { slow.sendLink("kim@example.org") }
            val second = launch(start = CoroutineStart.UNDISPATCHED) { slow.sendLink("kim@example.org") }
            answer.complete(LinkResult.SENT)
            first.join()
            second.join()

            assertEquals(listOf("kim@example.org"), asks)
            assertEquals(SignInStep.CHECK_MAIL, slow.state.value.step)
        }

    @Test
    fun `AC-6 tapping log in with the pasted link twice while the first is waiting redeems once`() =
        runBlocking<Unit> {
            val answer = CompletableDeferred<RedeemResult>()
            val tokens = mutableListOf<String>()
            val redeem: suspend (String, String?) -> RedeemResult = { t, _ ->
                tokens += t
                answer.await()
            }
            val slow = SignInFlow({ LinkResult.SENT }, redeem, { false })

            val first = launch(start = CoroutineStart.UNDISPATCHED) { slow.paste(token) }
            val second = launch(start = CoroutineStart.UNDISPATCHED) { slow.paste(token) }
            answer.complete(RedeemResult.SignedIn(kim))
            first.join()
            second.join()

            assertEquals(listOf(token), tokens)
            assertTrue(slow.state.value.signedIn)
        }
}
