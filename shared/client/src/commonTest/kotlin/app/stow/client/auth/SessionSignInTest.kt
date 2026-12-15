package app.stow.client.auth

import app.stow.api.LinkRequest
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * T-10 session manager, asking for a link and signing in (plan 003
 * `auth/Session.kt`; AC-5, AC-6). Statuses and bodies are the slice 002
 * server's: `POST /auth/link` answers 202 `link_sent`, 400 `invalid_email`,
 * 429 `too_many_requests` or 503 `mail_unavailable`; `POST /auth/session`
 * answers 200 with the session, 400 `nickname_required`, 400
 * `invalid_nickname` or 401 `invalid_token`.
 *
 * Required API (the result types are keys for the Danish texts, AC-42):
 * - `class SessionManager(api: StowApi, tokens: TokenStore, store: LocalStore)`
 * - `val state: StateFlow<SessionState>`; `enum class SessionState { SIGNED_OUT, SIGNED_IN }`
 * - `suspend fun requestLink(email: String): LinkResult`;
 *   `enum class LinkResult { SENT, INVALID_ADDRESS, TOO_MANY_TRIES, TRY_LATER }`
 * - `suspend fun redeem(token: String, nickname: String? = null): RedeemResult`;
 *   `sealed interface RedeemResult` with `data class SignedIn(val account: AccountDto)`
 *   and the objects `NicknameRequired`, `InvalidNickname`, `LinkExpired`, `Unavailable`
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class SessionSignInTest {
    // ---- AC-5 asking for a sign-in link -----------------------------------------

    @Test
    fun `AC-5 asks the server for a link to the address and says the mail is on its way on 202`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_LINK, HttpStatusCode.Accepted, resultBody("link_sent"))

            val result = phone.session.requestLink("kim@example.org")

            assertEquals(LinkResult.SENT, result)
            val sent = phone.server.requestsTo(Routes.AUTH_LINK).single()
            assertEquals(HttpMethod.Post, sent.method)
            assertEquals(LinkRequest("kim@example.org"), StowJson.decodeFromString(LinkRequest.serializer(), sent.body))
        }

    @Test
    fun `AC-5 gives the same answer for every address the server accepts`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_LINK, HttpStatusCode.Accepted, resultBody("link_sent"))

            val known = phone.session.requestLink("kim@example.org")
            val unknown = phone.session.requestLink("nobody@example.org")

            assertEquals(known, unknown)
        }

    @Test
    fun `AC-5 says the address is wrong on 400`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_LINK, HttpStatusCode.BadRequest, resultBody("invalid_email"))

            assertEquals(LinkResult.INVALID_ADDRESS, phone.session.requestLink("not an address"))
        }

    @Test
    fun `AC-5 says there were too many tries on 429`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_LINK, HttpStatusCode.TooManyRequests, resultBody("too_many_requests"))

            assertEquals(LinkResult.TOO_MANY_TRIES, phone.session.requestLink("kim@example.org"))
        }

    @Test
    fun `AC-5 says to try again later on 503`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_LINK, HttpStatusCode.ServiceUnavailable, resultBody("mail_unavailable"))

            assertEquals(LinkResult.TRY_LATER, phone.session.requestLink("kim@example.org"))
        }

    @Test
    fun `AC-5 never says the mail is on its way when no answer came`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.offline = true

            assertNotEquals(LinkResult.SENT, phone.session.requestLink("kim@example.org"))
        }

    // ---- AC-6 signing in with the token ------------------------------------------

    @Test
    fun `AC-6 signs in with the token and keeps the session token`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM))

            val result = phone.session.redeem(LINK_TOKEN)

            assertEquals(RedeemResult.SignedIn(KIM), result)
            assertEquals(NEW_SESSION, phone.tokens.get())
            assertEquals(SessionState.SIGNED_IN, phone.session.state.value)
        }

    @Test
    fun `AC-6 sends the token without a nickname the first time`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM))

            phone.session.redeem(LINK_TOKEN)

            val sent = phone.server.requestsTo(Routes.AUTH_SESSION).single()
            assertEquals(HttpMethod.Post, sent.method)
            assertEquals(LINK_TOKEN, sent.sessionRequest().token)
            assertNull(sent.sessionRequest().nickname)
        }

    @Test
    fun `AC-6 asks for a nickname on 400 nickname_required and is not signed in yet`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(
                Routes.AUTH_SESSION,
                HttpStatusCode.BadRequest,
                resultBody(ResultResponse.NICKNAME_REQUIRED),
            )

            val result = phone.session.redeem(LINK_TOKEN)

            assertEquals(RedeemResult.NicknameRequired, result)
            assertNull(phone.tokens.get())
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    @Test
    fun `AC-6 sends the same token again with the nickname and signs in`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(
                Routes.AUTH_SESSION,
                HttpStatusCode.BadRequest,
                resultBody(ResultResponse.NICKNAME_REQUIRED),
            )
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM))

            phone.session.redeem(LINK_TOKEN)
            val result = phone.session.redeem(LINK_TOKEN, nickname = "Kim")

            assertEquals(RedeemResult.SignedIn(KIM), result)
            val second = phone.server.requestsTo(Routes.AUTH_SESSION)[1].sessionRequest()
            assertEquals(LINK_TOKEN, second.token)
            assertEquals("Kim", second.nickname)
            assertEquals(NEW_SESSION, phone.tokens.get())
        }

    @Test
    fun `AC-6 asks again on 400 invalid_nickname and signs in with the next nickname`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(
                Routes.AUTH_SESSION,
                HttpStatusCode.BadRequest,
                resultBody(ResultResponse.INVALID_NICKNAME),
            )
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM))

            val first = phone.session.redeem(LINK_TOKEN, nickname = "   ")
            assertEquals(RedeemResult.InvalidNickname, first)
            assertNull(phone.tokens.get())

            val second = phone.session.redeem(LINK_TOKEN, nickname = "Kim")
            assertEquals(RedeemResult.SignedIn(KIM), second)
        }

    @Test
    fun `AC-6 says the link has expired or been used on 401 invalid_token`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(
                Routes.AUTH_SESSION,
                HttpStatusCode.Unauthorized,
                resultBody(ResultResponse.INVALID_TOKEN),
            )

            val result = phone.session.redeem(LINK_TOKEN)

            assertEquals(RedeemResult.LinkExpired, result)
            assertNull(phone.tokens.get())
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    @Test
    fun `AC-6 lets the user ask for a new link after an expired one`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(
                Routes.AUTH_SESSION,
                HttpStatusCode.Unauthorized,
                resultBody(ResultResponse.INVALID_TOKEN),
            )
            phone.server.reply(Routes.AUTH_LINK, HttpStatusCode.Accepted, resultBody("link_sent"))

            phone.session.redeem(LINK_TOKEN)

            assertEquals(LinkResult.SENT, phone.session.requestLink("kim@example.org"))
        }

    @Test
    fun `AC-6 is not signed in when the sign-in gets no answer`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.offline = true

            val result = phone.session.redeem(LINK_TOKEN)

            assertIs<RedeemResult.Unavailable>(result)
            assertNull(phone.tokens.get())
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    @Test
    fun `AC-6 is not signed in when the server fails with 500`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(
                Routes.AUTH_SESSION,
                HttpStatusCode.InternalServerError,
                resultBody(ResultResponse.INTERNAL_ERROR),
            )

            val result = phone.session.redeem(LINK_TOKEN)

            assertIs<RedeemResult.Unavailable>(result)
            assertNull(phone.tokens.get())
        }
}
