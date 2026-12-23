package app.stow.server.routes

import app.stow.server.testing.FakeMailer
import app.stow.server.testing.HelperWebTestSupport
import app.stow.server.testing.HelperWebTestSupport.HELPER_WEB_DIR
import app.stow.server.testing.HelperWebTestSupport.OWN_ORIGIN
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport.TOKEN_FORMAT
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SessionTestSupport.getMe
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.linkToken
import app.stow.server.testing.SessionTestSupport.result
import app.stow.server.testing.SessionTestSupport.sessionToken
import app.stow.server.testing.SessionTestSupport.setCookies
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.net.URI
import java.nio.file.Path
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 005 T-5, server half (AC-4, AC-5; plan 005 "Tokens", "Web session"):
 * signing in on the web.
 *
 * Contract assumed here (for the implementer), on top of `AuthLinkRouteTest`
 * and `AuthSessionRouteTest`, which describe the phone and stay as they are:
 * - `POST /auth/link` with `"web": true` mails
 *   `<STOW_PUBLIC_BASE_URL>/helper#token=<token>` (`/helper/#…` is fine too).
 * - `POST /auth/session` with `"web": true` answers `{"account": {...}}`
 *   without a `token` key; the session token is only in the cookie.
 * - It must carry this server's own `Origin`. A sign-in with another site's
 *   `Origin` is refused with or without the flag, because its answer sets the
 *   cookie: otherwise a page elsewhere could sign a helper in to an account
 *   that is not theirs. A refusal is `403` and does not use the link up.
 */
class WebSignInRouteTest {
    companion object {
        private const val EMAIL = "hanne@example.test"

        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    @TempDir
    lateinit var folder: Path

    private val clock = MutableClock(Instant.parse("2026-12-23T08:00:00Z"))
    private val mailer = FakeMailer()

    @BeforeTest
    fun freshDatabase() = HelperWebTestSupport.freshDatabase()

    private fun withServer(
        settings: Map<String, String> = emptyMap(),
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = HelperWebTestSupport.withServer(clock, settings, mailer, block = block)

    /** Asks for a link with [fields] beside the address and returns the link in the mail. */
    private suspend fun ApplicationTestBuilder.mailedLink(fields: String): URI {
        val json = """{"email": "$EMAIL"$fields}"""
        send(HttpMethod.Post, "/auth/link", json, OWN_ORIGIN).status shouldBe HttpStatusCode.Accepted
        return URI(Regex("""https?://\S+""").findAll(mailer.sent.last().body).single().value)
    }

    /** The token of a link asked for on the web. */
    private suspend fun ApplicationTestBuilder.webToken(): String {
        val fragment = mailedLink(""", "web": true""").rawFragment
        return withClue("the part after #") { fragment.shouldNotBeNull() }.substringAfter('=')
    }

    private suspend fun ApplicationTestBuilder.redeem(
        token: String,
        fields: String,
        origin: String? = OWN_ORIGIN,
    ): HttpResponse = send(HttpMethod.Post, "/auth/session", """{"token": "$token"$fields}""", origin)

    // ---- The link ----

    @Test
    fun `AC-4 a link asked for on the web opens the web app with the token after the hash`() =
        withServer {
            val link = mailedLink(""", "web": true""")

            "${link.scheme}://${link.authority}" shouldBe OWN_ORIGIN
            link.path.trimEnd('/') shouldBe "/helper"
            link.rawQuery.shouldBeNull()
            link.rawFragment.substringBefore('=') shouldBe "token"
            link.rawFragment.substringAfter('=') shouldMatch TOKEN_FORMAT
        }

    @Test
    fun `AC-4 a link asked for on the phone still opens the sign-in page`() =
        withServer {
            listOf("", """, "web": false""").forEach { fields ->
                val link = mailedLink(fields)
                withClue(fields) {
                    link.path shouldBe "/sign-in"
                    link.rawQuery.removePrefix("token=") shouldMatch TOKEN_FORMAT
                    link.rawFragment.shouldBeNull()
                }
            }
        }

    // ---- The session ----

    @Test
    fun `AC-4 a new helper gives a nickname and is signed in by the cookie alone`() =
        withServer {
            val token = webToken()

            val asked = redeem(token, """, "web": true""")
            asked.status shouldBe HttpStatusCode.BadRequest
            asked.result() shouldBe "nickname_required"
            asked.setCookies().shouldBeEmpty()

            val answer = redeem(token, """, "nickname": "Hanne", "web": true""")
            answer.status shouldBe HttpStatusCode.OK
            answer.json().keys shouldBe setOf("account")
            val cookie = answer.setCookies().single()
            cookie.has("HttpOnly") shouldBe true
            cookie.has("Secure") shouldBe true
            answer.bodyAsText() shouldNotContain cookie.value
            getMe(cookie = cookie.value).bodyAsText() shouldContain "Hanne"
        }

    @Test
    fun `AC-4 phone sign-in still gives the token in the body`() =
        withServer {
            listOf("", """, "web": false""").forEach { flag ->
                val answer = redeem(linkToken(EMAIL, clock), """, "nickname": "Kim"$flag""", origin = null)
                withClue(flag) {
                    answer.status shouldBe HttpStatusCode.OK
                    answer.json().keys shouldBe setOf("token", "account")
                    getMe(bearer = answer.sessionToken()).status shouldBe HttpStatusCode.OK
                }
            }
        }

    @Test
    fun `AC-5 a sign-in sent from another site is refused and leaves the link usable`() =
        withServer {
            val token = linkToken(EMAIL, clock)
            val evil = "https://evil.example.test"
            listOf(
                """, "web": true""" to evil,
                """, "web": true""" to "null",
                """, "web": true""" to null,
                "" to evil,
            ).forEach { (flag, origin) ->
                withClue("$flag from $origin") {
                    val answer = redeem(token, """, "nickname": "Hanne"$flag""", origin)
                    answer.status shouldBe HttpStatusCode.Forbidden
                    answer.setCookies().shouldBeEmpty()
                }
            }
            count("sessions") shouldBe 0
            count("accounts") shouldBe 0
            redeem(token, """, "nickname": "Hanne", "web": true""").status shouldBe HttpStatusCode.OK
        }

    // ---- Logs ----

    @Test
    fun `AC-5 web sign-in and the helper address log no token or email or path`() {
        val secrets = mutableListOf(EMAIL, "Nickname-Marker-W3", "path-marker-W4")
        val web = HelperWebTestSupport.webFolder(folder).toString()
        LogCapture().use { logs ->
            withServer(mapOf(HELPER_WEB_DIR to web)) {
                val token = webToken()
                secrets += token
                val fields = """, "nickname": "Nickname-Marker-W3", "web": true"""
                redeem(token, fields, origin = "https://evil.example.test")
                val session = redeem(token, fields).setCookies().single().value
                secrets += session
                redeem(token, fields).status shouldBe HttpStatusCode.Unauthorized
                send(HttpMethod.Patch, "/api/me", cookie = session)
                secrets += signIn(EMAIL, clock)
                client.get("/helper?token=$token")
                client.get("/helper/helper-web.js?token=$token").status shouldBe HttpStatusCode.OK
                client.get("/helper/path-marker-W4/$token")
            }
            LoggerFactory.getLogger(WebSignInRouteTest::class.java).error("capture-probe-W5")

            val text = logs.text()
            text shouldContain "capture-probe-W5"
            secrets.forEach { secret -> withClue(secret) { text shouldNotContain secret } }
        }
    }
}
