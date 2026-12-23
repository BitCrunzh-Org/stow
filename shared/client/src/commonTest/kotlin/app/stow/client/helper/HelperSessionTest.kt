package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.LinkRequest
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.WebSessionResponse
import app.stow.client.auth.ALEX
import app.stow.client.auth.KIM
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.LinkResult
import app.stow.client.auth.RedeemResult
import app.stow.client.auth.SessionServer
import app.stow.client.auth.accountBody
import app.stow.client.auth.resultBody
import app.stow.client.auth.sessionRequest
import app.stow.client.net.BASE_URL
import app.stow.client.net.respondJson
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-5 (AC-4, AC-5; plan 005 "Web session"): the helper's session in the browser. The session token is
 * in the HttpOnly cookie, which the browser sends by itself, so nothing here has or takes a token store.
 *
 * API (`HelperApi` and `HelperSession` from the plan, the rest chosen here), package `app.stow.client.helper`:
 * - `class HelperApi(baseUrl: String, engine: HttpClientEngine)` with `suspend fun me(): ApiResult<AccountDto>`;
 *   a 401 on any `/api` call made through it ends the session
 * - `sealed interface HelperState { Checking; SignedOut; Unreachable; data class SignedIn(val account: AccountDto) }`
 * - `class HelperSession(api: HelperApi)` with `val state: StateFlow<HelperState>` (first `Checking`),
 *   `suspend fun restore()` (`GET /api/me`), `suspend fun requestLink(email: String): LinkResult`,
 *   `suspend fun redeem(token: String, nickname: String? = null): RedeemResult` and
 *   `suspend fun signOut(): Boolean`, whether the session has ended
 *
 * Readings: a server that cannot be reached does not mean signed out. Only the server can remove the cookie, so
 * a sign-out it did not answer leaves the page signed in: saying "signed out" on a shared computer would be wrong.
 */
class HelperSessionTest {
    private val server = SessionServer()
    private val api = HelperApi(BASE_URL, server.scripted.engine)
    private val session = HelperSession(api)

    private fun webBody(account: AccountDto): String = StowJson.encodeToString(WebSessionResponse(account))

    private suspend fun signIn(account: AccountDto = KIM) {
        server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, webBody(account))
        session.redeem(LINK_TOKEN)
        assertEquals(HelperState.SignedIn(account), session.state.value)
    }

    // ---- Asking for a link and using it ----

    @Test
    fun `AC-4 a link is asked for as a web link`() =
        runTest {
            server.reply(Routes.AUTH_LINK, HttpStatusCode.Accepted, resultBody("link_sent"))

            assertEquals(LinkResult.SENT, session.requestLink(KIM.email))

            val body = server.requestsTo(Routes.AUTH_LINK).single().body
            assertEquals(LinkRequest(KIM.email, web = true), StowJson.decodeFromString(LinkRequest.serializer(), body))
        }

    @Test
    fun `AC-4 each answer to asking for a link is told apart`() =
        runTest {
            mapOf(
                HttpStatusCode.BadRequest to LinkResult.INVALID_ADDRESS,
                HttpStatusCode.TooManyRequests to LinkResult.TOO_MANY_TRIES,
                HttpStatusCode.ServiceUnavailable to LinkResult.TRY_LATER,
            ).forEach { (status, expected) ->
                val code = if (status == HttpStatusCode.TooManyRequests) "too_many_requests" else "other"
                val fresh = SessionServer().apply { reply(Routes.AUTH_LINK, status, resultBody(code)) }

                assertEquals(expected, HelperSession(HelperApi(BASE_URL, fresh.scripted.engine)).requestLink("kim@"))
            }
        }

    @Test
    fun `AC-4 a link signs the helper in on the web`() =
        runTest {
            server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, webBody(KIM))

            assertEquals(RedeemResult.SignedIn(KIM), session.redeem(LINK_TOKEN))

            assertEquals(HelperState.SignedIn(KIM), session.state.value)
            val sent = server.requestsTo(Routes.AUTH_SESSION).single().sessionRequest()
            assertEquals(LINK_TOKEN, sent.token)
            assertNull(sent.nickname)
            assertTrue(sent.web)
        }

    @Test
    fun `AC-4 a new helper gives a nickname with the same link`() =
        runTest {
            val asked = resultBody(ResultResponse.NICKNAME_REQUIRED)
            val refused = resultBody(ResultResponse.INVALID_NICKNAME)
            server.reply(Routes.AUTH_SESSION, HttpStatusCode.BadRequest, asked)
            server.reply(Routes.AUTH_SESSION, HttpStatusCode.BadRequest, refused)
            server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, webBody(KIM))

            assertEquals(RedeemResult.NicknameRequired, session.redeem(LINK_TOKEN))
            assertEquals(RedeemResult.InvalidNickname, session.redeem(LINK_TOKEN, "?"))
            assertEquals(RedeemResult.SignedIn(KIM), session.redeem(LINK_TOKEN, "Kim"))

            val sent = server.requestsTo(Routes.AUTH_SESSION).map { it.sessionRequest() }
            assertEquals(listOf(null, "?", "Kim"), sent.map { it.nickname })
            assertTrue(sent.all { it.token == LINK_TOKEN && it.web })
        }

    @Test
    fun `AC-4 a used link and a missing answer sign nobody in and nobody out`() =
        runTest {
            signIn()
            val used = SessionServer().scripted
            used.answerAll(HttpStatusCode.Unauthorized, resultBody(ResultResponse.INVALID_TOKEN))
            val signedOut = HelperSession(HelperApi(BASE_URL, used.engine))

            assertEquals(RedeemResult.LinkExpired, signedOut.redeem(LINK_TOKEN))
            assertFalse(signedOut.state.value is HelperState.SignedIn)
            server.offline = true
            assertEquals(RedeemResult.Unavailable, session.redeem(LINK_TOKEN))
            assertEquals(HelperState.SignedIn(KIM), session.state.value)
        }

    // ---- The cookie at start ----

    @Test
    fun `AC-4 the page asks the server at start whether the cookie still signs in`() =
        runTest {
            assertEquals(HelperState.Checking, session.state.value)
            server.reply(Routes.ME, HttpStatusCode.OK, accountBody(KIM))

            session.restore()

            assertEquals(HelperState.SignedIn(KIM), session.state.value)
            assertEquals(HttpMethod.Get, server.requestsTo(Routes.ME).single().method)
        }

    @Test
    fun `AC-4 no cookie or an old one means signed out`() =
        runTest {
            server.reply(Routes.ME, HttpStatusCode.Unauthorized, resultBody(ResultResponse.UNAUTHORIZED))

            session.restore()

            assertEquals(HelperState.SignedOut, session.state.value)
        }

    @Test
    fun `AC-4 a server that cannot be reached at start is not taken for signed out`() =
        runTest {
            server.offline = true
            session.restore()
            assertEquals(HelperState.Unreachable, session.state.value)

            server.offline = false
            server.reply(Routes.ME, HttpStatusCode.OK, accountBody(KIM))
            session.restore()

            assertEquals(HelperState.SignedIn(KIM), session.state.value)
        }

    // ---- The end of a session ----

    @Test
    fun `AC-4 signing out ends the session on the server`() =
        runTest {
            signIn()
            server.reply(Routes.AUTH_SIGN_OUT, HttpStatusCode.NoContent, "")

            assertTrue(session.signOut())

            assertEquals(HelperState.SignedOut, session.state.value)
            assertEquals(HttpMethod.Post, server.requestsTo(Routes.AUTH_SIGN_OUT).single().method)
        }

    @Test
    fun `AC-4 a sign-out the server did not carry out does not say signed out`() =
        runTest {
            signIn()
            server.reply(Routes.AUTH_SIGN_OUT, HttpStatusCode.Forbidden, resultBody(ResultResponse.WRONG_ORIGIN))

            assertFalse(session.signOut())
            assertEquals(HelperState.SignedIn(KIM), session.state.value)
            server.offline = true
            assertFalse(session.signOut())
            assertEquals(HelperState.SignedIn(KIM), session.state.value)
        }

    /** Ktor's browser engine throws a plain [Error], not an `IOException`, when the browser got no answer. */
    @Test
    fun `AC-4 a plain Error from the browser engine counts as no answer`() =
        runTest {
            signIn()
            server.scripted.failAll(Error("Fail to fetch"))
            assertFalse(session.signOut())
            assertEquals(HelperState.SignedIn(KIM), session.state.value)

            val opened = HelperSession(api)
            opened.restore()

            assertEquals(HelperState.Unreachable, opened.state.value)
        }

    @Test
    fun `AC-4 a 401 on any later request ends the session`() =
        runTest {
            signIn()
            server.reply(Routes.ME, HttpStatusCode.Unauthorized, resultBody(ResultResponse.UNAUTHORIZED))

            api.me()

            assertEquals(HelperState.SignedOut, session.state.value)
        }

    @Test
    fun `AC-4 a late answer about the old cookie does not touch a new sign-in`() =
        runTest {
            val late =
                listOf(
                    HttpStatusCode.Unauthorized to resultBody(ResultResponse.UNAUTHORIZED),
                    HttpStatusCode.OK to accountBody(ALEX),
                )
            late.forEach { (status, body) ->
                val fake = SessionServer().apply { reply(Routes.AUTH_SESSION, HttpStatusCode.OK, webBody(KIM)) }
                val arrived = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val usual = fake.scripted.answer
                fake.scripted.answer = { request ->
                    if (request.url.encodedPath == Routes.ME) {
                        arrived.complete(Unit)
                        release.await()
                        respondJson(status, body)
                    } else {
                        usual(request)
                    }
                }
                val opened = HelperSession(HelperApi(BASE_URL, fake.scripted.engine))

                val restoring = async { opened.restore() }
                arrived.await()
                opened.redeem(LINK_TOKEN)
                release.complete(Unit)
                restoring.await()

                assertEquals(HelperState.SignedIn(KIM), opened.state.value, "after a late $status")
            }
        }

    @Test
    fun `AC-4 the page sends no session token of its own`() =
        runTest {
            signIn()
            server.reply(Routes.ME, HttpStatusCode.OK, accountBody(KIM))
            session.restore()
            session.signOut()

            assertEquals(3, server.scripted.requests.size)
            server.scripted.requests.forEach { assertNull(it.headers[HttpHeaders.Authorization], "${it.url}") }
        }
}
