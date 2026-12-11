package app.stow.server.routes

import app.stow.api.AccountDto
import app.stow.api.StowJson
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.module
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport.getMe
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.patchMe
import app.stow.server.testing.SessionTestSupport.query
import app.stow.server.testing.SessionTestSupport.result
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SessionTestSupport.signOut
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.BeforeAll
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-5 (AC-10, AC-13 first part; design §8.1, §8.3): the signed-in user's own
 * account, and the session check on every `/api` route.
 *
 * Contract assumed here (for the implementer); sign-in and sessions are as
 * described on `AuthSessionRouteTest`:
 * - `GET /api/me` answers `200` with `AccountDto(email, nickname)` of the
 *   session's account as JSON, exactly the keys `email` and `nickname`.
 * - `PATCH /api/me` with `{"nickname": "<nickname>"}` changes the nickname
 *   (normalised with `Nicknames.normalise`) and answers `200` with the new
 *   `AccountDto`. An invalid or missing nickname gets
 *   `400 {"result":"invalid_nickname"}` and changes nothing. No other account
 *   field can be changed; other keys in the body are ignored.
 * - Every `/api` route without a valid session (no header, a garbage token, a
 *   wrong scheme, an expired or signed-out session) answers
 *   `401 {"result":"unauthorized"}`, the same body every time, and does nothing.
 *
 * Every test starts from an empty, migrated database.
 */
class MeRouteTest {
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

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    private fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { config = MapApplicationConfig() }
            application { module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, FakeMailer()) }
            block()
        }

    private data class Answer(
        val status: HttpStatusCode,
        val body: String,
    )

    private suspend fun HttpResponse.answer() = Answer(status, bodyAsText())

    private suspend fun HttpResponse.account(): AccountDto = StowJson.decodeFromString(bodyAsText())

    private fun nicknameJson(nickname: String) = buildJsonObject { put("nickname", nickname) }.toString()

    private fun storedAccounts(): List<AccountDto> =
        query("SELECT email, nickname FROM accounts ORDER BY id") {
            AccountDto(it.getString("email"), it.getString("nickname"))
        }

    // ---- AC-10: reading the account ----

    @Test
    fun `AC-10 a signed-in user reads their own email and nickname`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Alice")

            val response = getMe(bearer = token)

            response.status shouldBe HttpStatusCode.OK
            response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json
            response.account() shouldBe AccountDto(email = "alice@example.test", nickname = "Alice")
        }

    @Test
    fun `AC-10 the account answer holds only email and nickname`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Alice")

            getMe(bearer = token).json().keys shouldBe setOf("email", "nickname")
        }

    @Test
    fun `AC-10 the web app reads the account with its cookie`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Alice")

            getMe(cookie = token).account() shouldBe AccountDto("alice@example.test", "Alice")
        }

    // ---- AC-10: changing the nickname ----

    @Test
    fun `AC-10 a signed-in user changes their nickname`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Alice")

            val response = patchMe(nicknameJson("Ali"), bearer = token)

            response.status shouldBe HttpStatusCode.OK
            response.account() shouldBe AccountDto("alice@example.test", "Ali")
            getMe(bearer = token).account() shouldBe AccountDto("alice@example.test", "Ali")
            storedAccounts() shouldContainExactly listOf(AccountDto("alice@example.test", "Ali"))
        }

    @Test
    fun `AC-10 the new nickname is stored trimmed`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Alice")

            patchMe(nicknameJson("  Søren  "), cookie = token).account().nickname shouldBe "Søren"

            storedAccounts().single().nickname shouldBe "Søren"
        }

    @Test
    fun `AC-10 an invalid nickname gets 400 invalid_nickname and changes nothing`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Alice")
            val bodies = listOf("", "   ", "a".repeat(41), "Ali\u0000ce", "Ali\nce").map(::nicknameJson)

            (bodies + listOf("{}", """{"nickname": 42}""", """{"nickname": null}""")).forEach { body ->
                withClue(body) {
                    val response = patchMe(body, bearer = token)
                    response.status shouldBe HttpStatusCode.BadRequest
                    response.result() shouldBe "invalid_nickname"
                }
            }
            storedAccounts() shouldContainExactly listOf(AccountDto("alice@example.test", "Alice"))
        }

    @Test
    fun `AC-10 the email cannot be changed`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Alice")
            val body = """{"nickname": "Ali", "email": "mallory@example.test"}"""

            patchMe(body, bearer = token)

            storedAccounts().map { it.email } shouldContainExactly listOf("alice@example.test")
            getMe(bearer = token).account().email shouldBe "alice@example.test"
        }

    @Test
    fun `AC-10 changing the nickname changes only the signed-in user's account`() =
        withServer {
            val alice = signIn("alice@example.test", clock, nickname = "Alice")
            signIn("bob@example.test", clock, nickname = "Bob")

            patchMe(nicknameJson("Ali"), bearer = alice).status shouldBe HttpStatusCode.OK

            storedAccounts() shouldContainExactly
                listOf(AccountDto("alice@example.test", "Ali"), AccountDto("bob@example.test", "Bob"))
        }

    // ---- AC-13: every /api route needs a valid session ----

    @Test
    fun `AC-13 api routes without a valid session get the same 401`() =
        withServer {
            val expired = signIn("expired@example.test", clock)
            clock.advanceBy(Duration.ofDays(91))
            val signedOut = signIn("gone@example.test", clock)
            signOut(bearer = signedOut)

            val answers =
                listOf(
                    client.get("/api/me").answer(),
                    getMe(bearer = "A".repeat(43)).answer(),
                    getMe(bearer = "garbage").answer(),
                    getMe(cookie = "garbage").answer(),
                    getMe(bearer = expired).answer(),
                    getMe(bearer = signedOut).answer(),
                    getMe(cookie = signedOut).answer(),
                    client.get("/api/me") { header(HttpHeaders.Authorization, "Bearer") }.answer(),
                    client.get("/api/me") { header(HttpHeaders.Authorization, "Basic YWxpY2U6c2VjcmV0") }.answer(),
                    client.get("/api/me") { header(HttpHeaders.Cookie, "stow_session=$expired") }.answer(),
                    patchMe(nicknameJson("Mallory")).answer(),
                    patchMe(nicknameJson("Mallory"), bearer = expired).answer(),
                    patchMe(nicknameJson("Mallory"), cookie = signedOut).answer(),
                )

            answers.map { it.status }.toSet() shouldBe setOf(HttpStatusCode.Unauthorized)
            answers.toSet() shouldHaveSize 1
            answers.first().body shouldContain "unauthorized"
            storedAccounts().map { it.nickname }.toSet() shouldBe setOf("Nick")
        }

    @Test
    fun `AC-13 the 401 for api routes reveals nothing about the account`() =
        withServer {
            val token = signIn("alice@example.test", clock, nickname = "Nickname-Marker-Q2")
            signOut(bearer = token)

            val body = getMe(bearer = token).bodyAsText()

            listOf("alice", "Nickname-Marker-Q2", token).forEach { secret ->
                withClue(secret) { body shouldNotContain secret }
            }
        }

    @Test
    fun `AC-13 each user's session only ever returns that user's own account`() =
        withServer {
            val alice = signIn("alice@example.test", clock, nickname = "Alice")
            val bob = signIn("bob@example.test", clock, nickname = "Bob")
            val alicePhone = signIn("alice@example.test", clock, nickname = null)

            getMe(bearer = alice).account() shouldBe AccountDto("alice@example.test", "Alice")
            getMe(cookie = bob).account() shouldBe AccountDto("bob@example.test", "Bob")
            getMe(bearer = alicePhone).account() shouldBe AccountDto("alice@example.test", "Alice")
            getMe(bearer = bob).account() shouldBe AccountDto("bob@example.test", "Bob")
        }

    // ---- Privacy (design §8.5, §8.6) ----

    @Test
    fun `AC-10 reading and changing the account logs no email, token or nickname`() {
        val secrets = mutableListOf("alice@example.test", "Nickname-Marker-A1", "Nickname-Marker-B2")
        LogCapture().use { logs ->
            withServer {
                val token = signIn("alice@example.test", clock, nickname = "Nickname-Marker-A1")
                secrets += token
                getMe(bearer = token)
                patchMe(nicknameJson("Nickname-Marker-B2"), cookie = token)
                patchMe(nicknameJson("a".repeat(41)), bearer = token)
                getMe(bearer = "B".repeat(43))
            }
            LoggerFactory.getLogger(MeRouteTest::class.java).error("capture-probe-M9")

            val text = logs.text()
            text shouldContain "capture-probe-M9"
            secrets.forEach { secret -> withClue(secret) { text shouldNotContain secret } }
        }
    }
}
