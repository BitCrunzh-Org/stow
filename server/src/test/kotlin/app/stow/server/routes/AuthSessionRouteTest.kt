package app.stow.server.routes

import app.stow.server.auth.SignInLinks
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.module
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport.TOKEN_FORMAT
import app.stow.server.testing.SessionTestSupport.columnsOf
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SessionTestSupport.getMe
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.linkToken
import app.stow.server.testing.SessionTestSupport.postSession
import app.stow.server.testing.SessionTestSupport.query
import app.stow.server.testing.SessionTestSupport.redeem
import app.stow.server.testing.SessionTestSupport.result
import app.stow.server.testing.SessionTestSupport.sessionToken
import app.stow.server.testing.SessionTestSupport.setCookies
import app.stow.server.testing.SessionTestSupport.sha256
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SessionTestSupport.signOut
import app.stow.server.testing.SessionTestSupport.utc
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.BeforeAll
import org.slf4j.LoggerFactory
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-5 (AC-7, AC-8; ADR-0009; design §8.1, §8.5): redeeming a sign-in link,
 * creating the account, sessions and signing out.
 *
 * Contract assumed here (for the implementer):
 *
 * `POST /auth/session`, `Content-Type: application/json`, body
 * `{"token": "<link token>", "nickname": "<nickname>"}` (`nickname` optional).
 * - Valid link, address has an account: the link is used up, a session starts,
 *   `200` with `{"token": "<session token>", "account": {"email", "nickname"}}`.
 *   Any `nickname` sent is ignored (even an invalid one) and the stored one is
 *   kept.
 * - Valid link, no account yet, usable nickname (`Nicknames.normalise`): the
 *   account is created with the link's normalised address, the normalised
 *   nickname and `created_at` = now; then as above.
 * - Valid link, no account yet, no `nickname`: `400 {"result":"nickname_required"}`.
 *   Invalid nickname: `400 {"result":"invalid_nickname"}`. In both cases the
 *   link is NOT used up, so the app can ask for a nickname and send the same
 *   link again; it still expires 15 minutes after it was made (AC-6).
 *   Telling the holder of a valid link whether that address has an account
 *   reveals nothing: only the address owner has the link.
 * - Unknown, garbled, expired or used link: `401 {"result":"invalid_token"}`,
 *   the same for all, checked before the nickname. Nothing is stored.
 * - Not JSON or no `token` string: `400`.
 * - The session token is 256 random bits as 43 base64url characters; only its
 *   SHA-256 hash (of the UTF-8 text) is stored in `sessions.token_hash`, with
 *   `created_at` and `last_used_at` = now. One redeem makes one session.
 * - The same answer sets the web app's cookie `__Host-stow_session=<session token>`
 *   with `HttpOnly`, `Secure`, `SameSite=Lax` and `Path=/`, and no `Domain`.
 *   Lax (not Strict) so the web app still opens signed in when the helper
 *   follows a link from an email; Lax still keeps the cookie off cross-site
 *   POST and PATCH. The server sits behind a TLS proxy (ADR-0010), so the
 *   cookie must be marked Secure even though the connection to Ktor is plain
 *   HTTP (Ktor's `cookies.append` refuses Secure cookies on plain HTTP; write
 *   the `Set-Cookie` header yourself or configure forwarded headers).
 *
 * Sessions are accepted on every `/api` route from `Authorization: Bearer <token>` (the
 * phone) or the `__Host-stow_session` cookie (the web app). Each accepted use
 * sets `last_used_at` to now. A session whose `last_used_at` is more than 90
 * days ago is rejected with `401 {"result":"unauthorized"}`, like no session.
 *
 * `POST /auth/sign-out` with the bearer or the cookie ends that session at
 * once (other sessions of the account keep working), answers `204` and clears
 * the cookie (`__Host-stow_session=` with `Max-Age=0` or an `Expires` in the
 * past, `Path=/`, `Secure`). It answers `204` the same way without a valid
 * session.
 *
 * Every test starts from an empty, migrated database.
 */
class AuthSessionRouteTest {
    companion object {
        /** Starts the test database before any test runs (see `AuthLinkRouteTest`). */
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    private val start = Instant.parse("2026-12-15T08:00:00Z")
    private val clock = MutableClock(start)
    private val mailer = FakeMailer()

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    private fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { config = MapApplicationConfig() }
            application { module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, mailer) }
            block()
        }

    private data class Answer(
        val status: HttpStatusCode,
        val body: String,
    )

    private suspend fun HttpResponse.answer() = Answer(status, bodyAsText())

    private data class AccountRow(
        val email: String,
        val nickname: String,
        val createdAt: Instant,
    )

    private fun accounts(): List<AccountRow> =
        query("SELECT email, nickname, created_at FROM accounts ORDER BY id") {
            AccountRow(it.getString("email"), it.getString("nickname"), it.utc("created_at"))
        }

    private fun insertAccount(
        email: String,
        nickname: String,
    ) {
        TestDatabase.connect().use { connection ->
            connection.prepareStatement("INSERT INTO accounts (email, nickname, created_at) VALUES (?, ?, ?)").use {
                it.setString(1, email)
                it.setString(2, nickname)
                it.setObject(3, LocalDateTime.ofInstant(start, ZoneOffset.UTC))
                it.executeUpdate()
            }
        }
    }

    private fun lastUsedAt(token: String): Instant =
        query("SELECT last_used_at FROM sessions WHERE token_hash = ?", sha256(token)) { it.utc("last_used_at") }
            .single()

    private suspend fun ApplicationTestBuilder.meStatus(token: String): HttpStatusCode = getMe(bearer = token).status

    private fun advance(duration: Duration) = clock.advanceBy(duration)

    private val linkValidity: Duration = Duration.ofSeconds(SignInLinks.VALIDITY.inWholeSeconds)

    // ---- AC-7: the first link for a new address creates the account ----

    @Test
    fun `AC-7 the first link for a new address with a nickname creates the account and signs in`() =
        withServer {
            val response = redeem(linkToken("alice@example.test", clock), nickname = "Alice")

            response.status shouldBe HttpStatusCode.OK
            val account = response.json().getValue("account").jsonObject
            account.getValue("email").jsonPrimitive.content shouldBe "alice@example.test"
            account.getValue("nickname").jsonPrimitive.content shouldBe "Alice"
            accounts() shouldContainExactly listOf(AccountRow("alice@example.test", "Alice", start))
        }

    @Test
    fun `AC-7 the account gets the normalised address the link was asked for`() =
        withServer {
            client.post("/auth/link") {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("email", "  Alice@Example.TEST ") }.toString())
            }
            val token =
                URI(Regex("""https?://\S+""").find(mailer.sent.single().body)!!.value.trimEnd('.'))
                    .rawQuery
                    .removePrefix("token=")

            redeem(token, nickname = "Alice").status shouldBe HttpStatusCode.OK

            accounts().map { it.email } shouldContainExactly listOf("alice@example.test")
        }

    @Test
    fun `AC-7 the nickname is stored trimmed`() =
        withServer {
            redeem(linkToken("alice@example.test", clock), nickname = "  Alice  ").status shouldBe HttpStatusCode.OK

            accounts().single().nickname shouldBe "Alice"
        }

    @Test
    fun `AC-7 an account holds only id, email, nickname and when it was created`() {
        columnsOf("accounts") shouldBe setOf("id", "email", "nickname", "created_at")
    }

    @Test
    fun `AC-7 a new address without a nickname gets 400 nickname_required and creates nothing`() =
        withServer {
            val response = redeem(linkToken("alice@example.test", clock), nickname = null)

            response.status shouldBe HttpStatusCode.BadRequest
            response.result() shouldBe "nickname_required"
            response.setCookies().shouldBeEmpty()
            count("accounts") shouldBe 0
            count("sessions") shouldBe 0
        }

    @Test
    fun `AC-7 after nickname_required the same link still works when sent again with a nickname`() =
        withServer {
            val token = linkToken("alice@example.test", clock)
            redeem(token, nickname = null).status shouldBe HttpStatusCode.BadRequest
            advance(Duration.ofMinutes(5))

            redeem(token, nickname = "Alice").status shouldBe HttpStatusCode.OK

            accounts().map { it.nickname } shouldContainExactly listOf("Alice")
        }

    @Test
    fun `AC-7 an invalid nickname for a new address gets 400 invalid_nickname and keeps the link usable`() =
        withServer {
            val token = linkToken("alice@example.test", clock)
            listOf("", "   ", "a".repeat(41), "Ali\nce").forEach { nickname ->
                withClue(nickname) {
                    val response = redeem(token, nickname)
                    response.status shouldBe HttpStatusCode.BadRequest
                    response.result() shouldBe "invalid_nickname"
                }
            }
            count("accounts") shouldBe 0
            count("sessions") shouldBe 0

            redeem(token, nickname = "Alice").status shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-7 a link for an address that has an account signs in without a nickname`() =
        withServer {
            insertAccount("alice@example.test", "Alice")

            val response = redeem(linkToken("alice@example.test", clock), nickname = null)

            response.status shouldBe HttpStatusCode.OK
            response
                .json()
                .getValue("account")
                .jsonObject
                .getValue("nickname")
                .jsonPrimitive.content shouldBe "Alice"
            count("accounts") shouldBe 1
        }

    @Test
    fun `AC-7 a nickname sent for an existing account is ignored, even an invalid one`() =
        withServer {
            insertAccount("alice@example.test", "Alice")

            redeem(linkToken("alice@example.test", clock), nickname = "Mallory").status shouldBe HttpStatusCode.OK
            redeem(linkToken("alice@example.test", clock), nickname = "").status shouldBe HttpStatusCode.OK

            accounts().map { it.nickname } shouldContainExactly listOf("Alice")
        }

    @Test
    fun `AC-7 a second link for the same address signs in to the same account`() =
        withServer {
            signIn("alice@example.test", clock, nickname = "Alice")
            advance(Duration.ofDays(1))

            signIn("alice@example.test", clock, nickname = null)

            accounts() shouldContainExactly listOf(AccountRow("alice@example.test", "Alice", start))
        }

    // ---- AC-6 and AC-8: links that do not work ----

    @Test
    fun `AC-8 an unknown, garbled, expired or used link gets the same 401 and starts no session`() =
        withServer {
            val used = linkToken("used@example.test", clock)
            redeem(used, nickname = "Used").status shouldBe HttpStatusCode.OK
            val expired = linkToken("expired@example.test", clock)
            advance(linkValidity + Duration.ofSeconds(1))
            val unknown = "A".repeat(43)
            val garbled = "not a token"
            val sessionsBefore = count("sessions")

            val answers = listOf(used, expired, unknown, garbled, "").map { redeem(it, nickname = "Nick").answer() }

            answers.map { it.status }.toSet() shouldBe setOf(HttpStatusCode.Unauthorized)
            answers.toSet() shouldHaveSize 1
            answers.first().body shouldContain "invalid_token"
            count("sessions") shouldBe sessionsBefore
            accounts().map { it.email } shouldContainExactly listOf("used@example.test")
        }

    @Test
    fun `AC-8 an invalid link without a nickname gets 401, not nickname_required`() =
        withServer {
            val invalid = redeem("A".repeat(43), nickname = "Nick").answer()
            invalid.status shouldBe HttpStatusCode.Unauthorized

            redeem("A".repeat(43), nickname = null).answer() shouldBe invalid
        }

    @Test
    fun `AC-8 a link expires 15 minutes after it was made, even after nickname_required`() =
        withServer {
            val token = linkToken("alice@example.test", clock)
            redeem(token, nickname = null).status shouldBe HttpStatusCode.BadRequest
            advance(linkValidity + Duration.ofSeconds(1))

            redeem(token, nickname = "Alice").status shouldBe HttpStatusCode.Unauthorized
            count("accounts") shouldBe 0
        }

    @Test
    fun `AC-8 a body that is not JSON or has no token gets 400`() =
        withServer {
            listOf("{", "token", "{}", """{"token": 42}""", """{"nickname": "Alice"}""").forEach { body ->
                withClue(body) { postSession(body).status shouldBe HttpStatusCode.BadRequest }
            }
            count("sessions") shouldBe 0
        }

    @Test
    fun `AC-8 a session token is not a sign-in link`() =
        withServer {
            val session = signIn("alice@example.test", clock)

            redeem(session, nickname = null).status shouldBe HttpStatusCode.Unauthorized
        }

    @Test
    fun `AC-8 a sign-in link is not a session`() =
        withServer {
            insertAccount("alice@example.test", "Alice")
            val link = linkToken("alice@example.test", clock)

            getMe(bearer = link).status shouldBe HttpStatusCode.Unauthorized
            getMe(cookie = link).status shouldBe HttpStatusCode.Unauthorized
        }

    // ---- AC-8: starting a session ----

    @Test
    fun `AC-8 using a link returns a random 256-bit session token`() =
        withServer {
            val first = signIn("alice@example.test", clock)
            val second = signIn("alice@example.test", clock)

            first shouldMatch TOKEN_FORMAT
            second shouldMatch TOKEN_FORMAT
            first shouldNotBe second
        }

    @Test
    fun `AC-8 only the SHA-256 hash of the session token is stored`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            count("sessions") shouldBe 1
            count("sessions", "token_hash = ?", sha256(token)) shouldBe 1
            val stored =
                query("SELECT * FROM sessions") { rows ->
                    (1..rows.metaData.columnCount).map { rows.getString(it).orEmpty() }
                }.single()
            stored.forEach { value -> value shouldNotContain token }
        }

    @Test
    fun `AC-8 a new session records when it was created and last used`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            query("SELECT created_at, last_used_at FROM sessions") { it.utc("created_at") to it.utc("last_used_at") }
                .single() shouldBe (start to start)
            lastUsedAt(token) shouldBe start
        }

    @Test
    fun `AC-8 sessions store no password, user agent or IP address`() {
        columnsOf("sessions") shouldBe setOf("id", "token_hash", "account_id", "created_at", "last_used_at")
    }

    @Test
    fun `AC-8 the sign-in answer sets an HttpOnly, Secure, SameSite=Lax session cookie for the whole site`() =
        withServer {
            val response = redeem(linkToken("alice@example.test", clock), nickname = "Alice")

            val cookie = response.setCookies().single()
            cookie.value shouldBe response.sessionToken()
            cookie.has("HttpOnly") shouldBe true
            cookie.has("Secure") shouldBe true
            cookie["SameSite"]?.lowercase() shouldBe "lax"
            cookie["Path"] shouldBe "/"
            cookie.has("Domain") shouldBe false
        }

    @Test
    fun `AC-8 the session works as a bearer token`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            getMe(bearer = token).status shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-8 the session works as the web app's cookie`() =
        withServer {
            val response = redeem(linkToken("alice@example.test", clock), nickname = "Alice")
            val cookie = response.setCookies().single().value

            getMe(cookie = cookie).status shouldBe HttpStatusCode.OK
        }

    // ---- AC-8: 90 days without use ----

    @Test
    fun `AC-8 each use moves the session's last use to now`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(3).plusHours(2))

            meStatus(token) shouldBe HttpStatusCode.OK

            lastUsedAt(token) shouldBe start + Duration.ofDays(3).plusHours(2)
        }

    @Test
    fun `AC-8 use by cookie also moves the session's last use`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(10))

            getMe(cookie = token).status shouldBe HttpStatusCode.OK

            lastUsedAt(token) shouldBe start + Duration.ofDays(10)
        }

    @Test
    fun `AC-8 a session still works just under 90 days after its last use`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(90).minusSeconds(1))

            meStatus(token) shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-8 a session unused for more than 90 days is rejected with 401`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(90).plusSeconds(1))

            val response = getMe(bearer = token)

            response.status shouldBe HttpStatusCode.Unauthorized
            response.answer() shouldBe getMe().answer()
        }

    @Test
    fun `AC-8 a rejected expired session does not come back to life`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(91))
            meStatus(token) shouldBe HttpStatusCode.Unauthorized

            advance(Duration.ofMinutes(1))

            meStatus(token) shouldBe HttpStatusCode.Unauthorized
            getMe(cookie = token).status shouldBe HttpStatusCode.Unauthorized
        }

    @Test
    fun `AC-8 a session used every 80 days keeps working long past 90 days after it started`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            repeat(4) { round ->
                advance(Duration.ofDays(80))
                withClue("day ${80 * (round + 1)}") { meStatus(token) shouldBe HttpStatusCode.OK }
            }
            lastUsedAt(token) shouldBe start + Duration.ofDays(320)
        }

    @Test
    fun `AC-8 the 90 days are counted from the last use, not from sign-in`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(60))
            meStatus(token) shouldBe HttpStatusCode.OK

            advance(Duration.ofDays(90).plusSeconds(1))

            meStatus(token) shouldBe HttpStatusCode.Unauthorized
        }

    // ---- AC-8: the web app's cookie lasts 90 days from its last use ----

    private val ninetyDaysInSeconds = Duration.ofDays(90).seconds.toString()

    @Test
    fun `AC-8 the sign-in cookie lasts 90 days, not only until the browser closes`() =
        withServer {
            val cookie = redeem(linkToken("alice@example.test", clock), nickname = "Alice").setCookies().single()

            cookie["Max-Age"] shouldBe ninetyDaysInSeconds
        }

    @Test
    fun `AC-8 each use by cookie re-sends the same cookie with a fresh 90 days`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(30))

            val response = getMe(cookie = token)

            response.status shouldBe HttpStatusCode.OK
            val renewed = response.setCookies().single()
            renewed.value shouldBe token
            renewed["Max-Age"] shouldBe ninetyDaysInSeconds
            renewed.has("HttpOnly") shouldBe true
            renewed.has("Secure") shouldBe true
            renewed["SameSite"]?.lowercase() shouldBe "lax"
            renewed["Path"] shouldBe "/"
            renewed.has("Domain") shouldBe false
        }

    @Test
    fun `AC-8 use by bearer token sets no cookie, the phone keeps its token itself`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(30))

            val response = getMe(bearer = token)

            response.status shouldBe HttpStatusCode.OK
            response.setCookies().shouldBeEmpty()
        }

    @Test
    fun `AC-8 a rejected request does not renew the session cookie`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            advance(Duration.ofDays(90).plusSeconds(1))

            val expired = getMe(cookie = token)
            val unknown = getMe(cookie = "A".repeat(43))

            expired.status shouldBe HttpStatusCode.Unauthorized
            unknown.status shouldBe HttpStatusCode.Unauthorized
            expired.setCookies().filter { it.value.isNotEmpty() }.shouldBeEmpty()
            unknown.setCookies().filter { it.value.isNotEmpty() }.shouldBeEmpty()
        }

    // ---- AC-8: signing out ----

    @Test
    fun `AC-8 signing out with the bearer token ends that session at once`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            signOut(bearer = token).status shouldBe HttpStatusCode.NoContent

            getMe(bearer = token).status shouldBe HttpStatusCode.Unauthorized
            getMe(cookie = token).status shouldBe HttpStatusCode.Unauthorized
        }

    @Test
    fun `AC-8 signing out with the cookie ends that session at once`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            signOut(cookie = token).status shouldBe HttpStatusCode.NoContent

            getMe(cookie = token).status shouldBe HttpStatusCode.Unauthorized
            getMe(bearer = token).status shouldBe HttpStatusCode.Unauthorized
        }

    @Test
    fun `AC-8 signing out clears the session cookie`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val cleared = signOut(cookie = token).setCookies().single()

            cleared.value shouldBe ""
            cleared["Path"] shouldBe "/"
            cleared.has("Secure") shouldBe true
            val maxAgeZero = cleared["Max-Age"]?.toLongOrNull()?.let { it <= 0 } ?: false
            val expiresInPast =
                cleared["Expires"]?.let {
                    ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().isBefore(start)
                } ?: false
            withClue("Max-Age=0 or Expires in the past") { (maxAgeZero || expiresInPast) shouldBe true }
        }

    @Test
    fun `AC-8 signing out one session leaves the account's other sessions working`() =
        withServer {
            val phone = signIn("alice@example.test", clock)
            val web = signIn("alice@example.test", clock)

            signOut(bearer = phone).status shouldBe HttpStatusCode.NoContent

            meStatus(phone) shouldBe HttpStatusCode.Unauthorized
            meStatus(web) shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-8 signing out one user leaves other users signed in`() =
        withServer {
            val alice = signIn("alice@example.test", clock)
            val bob = signIn("bob@example.test", clock)

            signOut(bearer = alice)

            meStatus(bob) shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-8 signing out again or without a session answers 204 and changes nothing`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val other = signIn("alice@example.test", clock)
            signOut(bearer = token)

            signOut(bearer = token).status shouldBe HttpStatusCode.NoContent
            signOut().status shouldBe HttpStatusCode.NoContent
            signOut(bearer = "A".repeat(43)).status shouldBe HttpStatusCode.NoContent

            meStatus(other) shouldBe HttpStatusCode.OK
        }

    // ---- Privacy (design §8.5, §8.6) ----

    @Test
    fun `AC-8 signing up, signing in, using and ending a session log no email, token or nickname`() {
        val secrets = mutableListOf("alice@example.test", "Alice@Example.TEST", "Nickname-Marker-R5")
        LogCapture().use { logs ->
            withServer {
                client.post("/auth/link") {
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject { put("email", "Alice@Example.TEST") }.toString())
                }
                val link =
                    URI(Regex("""https?://\S+""").find(mailer.sent.single().body)!!.value.trimEnd('.'))
                        .rawQuery
                        .removePrefix("token=")
                secrets += link
                redeem(link, nickname = null)
                val session = redeem(link, nickname = "Nickname-Marker-R5").sessionToken()
                secrets += session
                getMe(bearer = session)
                getMe(cookie = session)
                redeem(link, nickname = "Nickname-Marker-R5")
                signOut(cookie = session)
                getMe(bearer = session)
            }
            LoggerFactory.getLogger(AuthSessionRouteTest::class.java).error("capture-probe-S7")

            val text = logs.text()
            text shouldContain "capture-probe-S7"
            secrets.forEach { secret -> withClue(secret) { text shouldNotContain secret } }
        }
    }
}
