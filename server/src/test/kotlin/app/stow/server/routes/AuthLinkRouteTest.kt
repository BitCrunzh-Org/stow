package app.stow.server.routes

import app.stow.server.auth.SignInLinks
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.mail.Mailer
import app.stow.server.module
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import app.stow.server.testing.ThrowingMailer
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.Database
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Timeout
import org.slf4j.LoggerFactory
import java.net.URI
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-4 (AC-5, AC-9, AC-11; ADR-0009; design §8.5): `POST /auth/link` asks for
 * a sign-in link by email.
 *
 * Contract assumed here (for the implementer):
 * - `Application.module(config: ServerConfig, clock: java.time.Clock, mailer: Mailer = SmtpMailer(config))`.
 *   Tests pass a [FakeMailer]; the clock drives link expiry and rate limits.
 * - Request: `POST /auth/link`, `Content-Type: application/json`, body
 *   `{"email": "<address>"}`. No session is needed.
 * - A usable address (see `EmailAddresses.normalise`) gets `202 Accepted`
 *   with the same body whether or not it has an account (AC-5); sign-up is
 *   open, so every address is mailed (AC-11). The email is handed to the
 *   [FakeMailer] before the response is sent, addressed to the normalised
 *   address. Asking for a link never creates an account (that is AC-7, T-5).
 * - Text that is not a usable address, a missing `email` or a body that is
 *   not JSON gives `400 Bad Request`, sends nothing and stores nothing.
 * - The email has a fixed Danish subject and text and one link:
 *   `<STOW_PUBLIC_BASE_URL>/<path>?token=<token>`, where the path is the
 *   implementer's choice and `token` is the raw token of `SignInLinksTest`.
 *   Nothing else in it depends on the address or its account.
 * - Rate limits (AC-9), counted over one hour by the injected clock: more than
 *   `linkLimitPerAddress` requests for one normalised address, or more than
 *   `linkLimitPerIp` from one client IP, give `429 Too Many Requests`, send
 *   nothing and store no link. Every request with a usable address counts,
 *   whether or not it has an account.
 * - The client IP is the last (rightmost) `X-Forwarded-For` entry, which the
 *   reverse proxy in front of the server (ADR-0010) adds; without the header
 *   it is the connection's remote address.
 *
 * Expected but not tested here: rate-limit state keeps no raw IP addresses
 * (for example it keys on a hash), and nothing in this flow logs the address.
 *
 * Every test starts from an empty, migrated database.
 */
class AuthLinkRouteTest {
    companion object {
        /**
         * Resolves the test database (and starts the Testcontainers MariaDB when
         * `STOW_TEST_DB_URL` is not set) before any test runs, so the image pull
         * and container start never count against a test's `@Timeout`.
         */
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val MB = 1024L * 1024L
    }

    private val baseUrl = TestEnv.valid().getValue(TestEnv.PUBLIC_BASE_URL)
    private val start = Instant.parse("2026-12-15T08:00:00Z")
    private val clock = MutableClock(start)
    private val mailer = FakeMailer()

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    // ---- helpers ----

    private fun withServer(
        env: Map<String, String> = TestEnv.forTestDatabase(),
        mailer: Mailer = this.mailer,
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment { config = MapApplicationConfig() }
        application { module(ServerConfig.fromEnv(env), clock, mailer) }
        block()
    }

    private suspend fun ApplicationTestBuilder.requestLink(
        email: String,
        forwardedFor: String? = null,
    ): HttpResponse = postLink(buildJsonObject { put("email", email) }.toString(), forwardedFor)

    private suspend fun ApplicationTestBuilder.postLink(
        json: String,
        forwardedFor: String? = null,
    ): HttpResponse =
        client.post("/auth/link") {
            contentType(ContentType.Application.Json)
            forwardedFor?.let { header(HttpHeaders.XForwardedFor, it) }
            setBody(json)
        }

    /** Everything a caller can see of an answer. */
    private data class Answer(
        val status: HttpStatusCode,
        val contentType: ContentType?,
        val body: String,
    )

    private suspend fun HttpResponse.answer() = Answer(status, contentType()?.withoutParameters(), bodyAsText())

    private val linkPattern = Regex("""https?://[^\s<>"']+""")

    private fun FakeMailer.Mail.links(): List<String> {
        val found = linkPattern.findAll(body).map { it.value }
        return found.map { it.trimEnd('.', ',', ')', ';', ':') }.toList()
    }

    private fun FakeMailer.Mail.link(): String = links().single()

    private fun FakeMailer.Mail.token(): String =
        URI(link())
            .rawQuery
            .orEmpty()
            .split('&')
            .single { it.startsWith("token=") }
            .removePrefix("token=")

    private fun insertAccount(
        email: String,
        nickname: String,
    ): Long =
        TestDatabase.connect().use { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO accounts (email, nickname, created_at) VALUES (?, ?, ?)",
                    arrayOf("id"),
                ).use { insert ->
                    insert.setString(1, email)
                    insert.setString(2, nickname)
                    insert.setTimestamp(3, Timestamp.from(start))
                    insert.executeUpdate()
                    insert.generatedKeys.use { keys ->
                        keys.next()
                        keys.getLong(1)
                    }
                }
        }

    private fun insertTask(
        accountId: Long,
        title: String,
        note: String,
    ) {
        TestDatabase.connect().use { connection ->
            connection
                .prepareStatement(
                    """
                    INSERT INTO tasks (account_id, id, title, note, start_date, task_type, time_mode,
                        preferred_time, duration_minutes, anchored, priority, energy, rest_after_minutes,
                        repeat_kind, cancel_near_kind, auto_move_off, if_not_done, is_private, created_at, updated_at)
                    VALUES (?, 'task-1', ?, ?, '2026-12-15', 'HOUSEHOLD', 'FLEXIBLE', 'MORNING', 30, FALSE,
                        'NORMAL', 2, 0, 'NONE', 'FOLLOW_USER', FALSE, 'REPLAN', TRUE, ?, ?)
                    """.trimIndent(),
                ).use { insert ->
                    insert.setLong(1, accountId)
                    insert.setString(2, title)
                    insert.setString(3, note)
                    insert.setTimestamp(4, Timestamp.from(start))
                    insert.setTimestamp(5, Timestamp.from(start))
                    insert.executeUpdate()
                }
        }
    }

    private fun countRows(
        table: String,
        where: String = "TRUE",
        vararg values: String,
    ): Int =
        TestDatabase.connect().use { connection ->
            connection.prepareStatement("SELECT COUNT(*) FROM $table WHERE $where").use { query ->
                values.forEachIndexed { index, value -> query.setString(index + 1, value) }
                query.executeQuery().use { rows ->
                    rows.next()
                    rows.getInt(1)
                }
            }
        }

    private fun linksStoredFor(email: String): Int = countRows("sign_in_tokens", "email = ?", email)

    private fun signInLinks() = SignInLinks(Database.connect(TestDatabase.dataSource()), clock)

    // ---- AC-5 and AC-11: asking for a link ----

    @Test
    fun `AC-5 answers 202 and sends one email with a sign-in link to the address`() =
        withServer {
            val response = requestLink("alice@example.test")

            response.status shouldBe HttpStatusCode.Accepted
            mailer.sent.map { it.to } shouldContainExactly listOf("alice@example.test")
            mailer.sent.single().links() shouldHaveSize 1
        }

    @Test
    fun `AC-5 gives the same answer whether or not the address has an account`() =
        withServer {
            insertAccount("alice@example.test", "Alice")

            val withAccount = requestLink("alice@example.test").answer()
            val withoutAccount = requestLink("bob@example.test").answer()

            withAccount shouldBe withoutAccount
            mailer.sent.map { it.to } shouldContainExactly listOf("alice@example.test", "bob@example.test")
        }

    @Test
    fun `AC-5 the link starts with the public base URL and carries a 256-bit token`() =
        withServer {
            requestLink("alice@example.test")

            val mail = mailer.sent.single()
            mail.link() shouldStartWith "$baseUrl/"
            mail.token() shouldMatch Regex("[A-Za-z0-9_-]{43}")
        }

    @Test
    fun `AC-11 an address without an account gets a link that signs in that address`() =
        withServer {
            requestLink("new.person@example.test")

            signInLinks().consume(mailer.sent.single().token()) shouldBe "new.person@example.test"
        }

    @Test
    fun `AC-5 each request sends its own email with a new link`() =
        withServer {
            requestLink("alice@example.test")
            requestLink("alice@example.test")

            mailer.sent shouldHaveSize 2
            mailer.sent[0].token() shouldNotBe mailer.sent[1].token()
        }

    @Test
    fun `AC-5 the email holds nothing about the user's account or plan`() =
        withServer {
            val accountId = insertAccount("alice@example.test", "Nickname-Marker-K4")
            insertTask(accountId, title = "Title-Marker-P8 tandlæge", note = "Note-Marker-Z3")

            requestLink("alice@example.test")

            val mail = mailer.sent.single()
            listOf("Nickname-Marker-K4", "Title-Marker-P8", "tandlæge", "Note-Marker-Z3", "alice@").forEach { marker ->
                withClue(marker) {
                    mail.subject shouldNotContain marker
                    mail.body shouldNotContain marker
                }
            }
        }

    @Test
    fun `AC-5 the email text is the same for every address apart from the link`() =
        withServer {
            insertAccount("alice@example.test", "Alice")

            requestLink("alice@example.test")
            requestLink("bob@example.test")

            val (alice, bob) = mailer.sent
            alice.subject.isNotBlank() shouldBe true
            alice.subject shouldBe bob.subject
            alice.body.replace(alice.link(), "<link>") shouldBe bob.body.replace(bob.link(), "<link>")
        }

    @Test
    fun `AC-5 trims and lower-cases the address before mailing and storing it`() =
        withServer {
            requestLink("  Alice@Example.TEST ").status shouldBe HttpStatusCode.Accepted

            mailer.sent.single().to shouldBe "alice@example.test"
            linksStoredFor("alice@example.test") shouldBe 1
            countRows("sign_in_tokens") shouldBe 1
            signInLinks().consume(mailer.sent.single().token()) shouldBe "alice@example.test"
        }

    @Test
    fun `AC-5 asking for a link does not create an account`() =
        withServer {
            requestLink("alice@example.test")

            countRows("accounts") shouldBe 0
        }

    @Test
    fun `AC-5 text that is not an email address gets 400 and sends nothing`() =
        withServer {
            val answers =
                listOf("", "alice", "alice@", "@example.test", "alice@example.test\r\nBcc: mallory@example.test")
                    .map { requestLink(it).answer() }

            answers.map { it.status }.toSet() shouldBe setOf(HttpStatusCode.BadRequest)
            answers.toSet() shouldHaveSize 1
            mailer.sent.shouldBeEmpty()
            countRows("sign_in_tokens") shouldBe 0
        }

    @Test
    fun `AC-5 a request without an email or with a body that is not JSON gets 400 and sends nothing`() =
        withServer {
            listOf("{}", """{"mail": "alice@example.test"}""", """{"email": 42}""", "alice@example.test", "{")
                .forEach { body ->
                    withClue(body) { postLink(body).status shouldBe HttpStatusCode.BadRequest }
                }

            mailer.sent.shouldBeEmpty()
        }

    @Test
    fun `AC-5 a request body over 2 KB gets 400 like an invalid address and sends nothing`() =
        withServer {
            val invalid = requestLink("alice").answer()
            val valid = buildJsonObject { put("email", "alice@example.test") }.toString()
            // A valid request padded with an extra field to the given number of bytes.
            val bodies =
                listOf(2_049, 65_536).map { size ->
                    valid.dropLast(1) + ",\"pad\":\"" + "x".repeat(size - valid.length - 9) + "\"}"
                }

            bodies.forEach { body ->
                withClue("${body.length} bytes") {
                    Json.parseToJsonElement(body).toString() shouldContain "\"email\":\"alice@example.test\""
                    body.toByteArray().size shouldBe body.length
                    postLink(body).answer() shouldBe invalid
                }
            }
            bodies.map { it.length } shouldContainExactly listOf(2_049, 65_536)
            invalid.status shouldBe HttpStatusCode.BadRequest
            mailer.sent.shouldBeEmpty()
            countRows("sign_in_tokens") shouldBe 0
        }

    /**
     * A request body made on the fly: a valid sign-in request that starts
     * `{"email":"alice@example.test","pad":"xxx…` and goes on for [total]
     * bytes, or, when [hangAfter] is set, stops after that many bytes and then
     * never ends. [written] counts the bytes handed to the server so far.
     * [declaredLength] is sent as `Content-Length`; null sends none (chunked).
     */
    private class StreamedBody(
        private val total: Long = Long.MAX_VALUE,
        private val hangAfter: Long? = null,
        private val declaredLength: Long? = null,
    ) : OutgoingContent.WriteChannelContent() {
        val written = AtomicLong()

        override val contentType: ContentType = ContentType.Application.Json
        override val contentLength: Long? get() = declaredLength

        override suspend fun writeTo(channel: ByteWriteChannel) {
            val head = "{\"email\":\"alice@example.test\",\"pad\":\"".toByteArray()
            val limit = minOf(total, hangAfter ?: Long.MAX_VALUE)
            channel.writeFully(head)
            channel.flush()
            written.addAndGet(head.size.toLong())
            val chunk = ByteArray(CHUNK) { 'x'.code.toByte() }
            while (written.get() < limit) {
                val size = minOf(CHUNK.toLong(), limit - written.get()).toInt()
                channel.writeFully(chunk, 0, size)
                channel.flush()
                written.addAndGet(size.toLong())
            }
            if (hangAfter != null) awaitCancellation()
        }

        private companion object {
            const val CHUNK = 64 * 1024
        }
    }

    private suspend fun ApplicationTestBuilder.postStreamed(body: StreamedBody): HttpResponse {
        val path = "/auth/link"
        return client.post(path) { setBody(body) }
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    fun `AC-5 a chunked request body far over 2 KB gets 400 without the server reading all of it`() =
        withServer {
            val invalid = requestLink("alice").answer()
            val body = StreamedBody(total = 512 * MB)

            val answer = postStreamed(body).answer()

            answer shouldBe invalid
            withClue("bytes the server pulled from a 512 MB body") {
                (body.written.get() < 16 * MB) shouldBe true
            }
            mailer.sent.shouldBeEmpty()
            countRows("sign_in_tokens") shouldBe 0
        }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    fun `AC-5 a chunked request body that never ends gets 400`() =
        withServer {
            val invalid = requestLink("alice").answer()

            postStreamed(StreamedBody(hangAfter = 8 * 1024)).answer() shouldBe invalid

            mailer.sent.shouldBeEmpty()
            countRows("sign_in_tokens") shouldBe 0
        }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    fun `AC-5 a Content-Length over 2 KB gets 400 before the body is read`() =
        withServer {
            val invalid = requestLink("alice").answer()
            // Declares 10 MB but sends only a short, valid start and then waits
            // forever: only a server that rejects on the header alone answers.
            val body = StreamedBody(hangAfter = 64, declaredLength = 10 * MB)

            postStreamed(body).answer() shouldBe invalid

            // The server answers on the header alone, so the client may not have
            // finished writing its short start by then: at most 64 bytes went out.
            withClue("bytes the client sent") { body.written.get() shouldBeLessThanOrEqual 64L }
            mailer.sent.shouldBeEmpty()
            countRows("sign_in_tokens") shouldBe 0
        }

    // ---- AC-5: the mail server fails (design §8.6) ----

    @Test
    fun `AC-5 when the mail server fails the answer is 503 mail_unavailable, the same with or without an account`() =
        withServer(mailer = ThrowingMailer()) {
            insertAccount("alice@example.test", "Alice")

            val withAccount = requestLink("alice@example.test").answer()
            val withoutAccount = requestLink("bob@example.test").answer()

            withAccount.status shouldBe HttpStatusCode.ServiceUnavailable
            Json.parseToJsonElement(withAccount.body) shouldBe
                Json.parseToJsonElement("""{"result":"mail_unavailable"}""")
            withAccount shouldBe withoutAccount
        }

    @Test
    fun `AC-5 when the mail server fails the log holds neither the address nor the failure message`() {
        LogCapture().use { logs ->
            withServer(mailer = ThrowingMailer()) {
                insertAccount("alice@example.test", "Alice")

                requestLink("alice@example.test").status shouldBe HttpStatusCode.ServiceUnavailable
                requestLink("Bob@Example.test").status shouldBe HttpStatusCode.ServiceUnavailable
            }
            // Proves the capture sees events, so a clean log is not an empty one.
            LoggerFactory.getLogger(AuthLinkRouteTest::class.java).error("capture-probe-M2")

            val text = logs.text()
            text shouldContain "capture-probe-M2"
            listOf("alice@example.test", "bob@example.test", "Bob@Example.test", ThrowingMailer.MESSAGE_MARKER)
                .forEach { secret -> withClue(secret) { text shouldNotContain secret } }
        }
    }

    // ---- AC-9: rate limits per address ----

    @Test
    fun `AC-9 the sixth request for one address within an hour gets 429 and sends no email`() =
        withServer {
            repeat(5) { requestLink("alice@example.test").status shouldBe HttpStatusCode.Accepted }

            requestLink("alice@example.test").status shouldBe HttpStatusCode.TooManyRequests

            mailer.sent shouldHaveSize 5
            linksStoredFor("alice@example.test") shouldBe 5
        }

    @Test
    fun `AC-9 the per-address limit answers the same whether or not the address has an account`() =
        withServer {
            insertAccount("alice@example.test", "Alice")

            val alice = List(6) { requestLink("alice@example.test").answer() }
            val bob = List(6) { requestLink("bob@example.test").answer() }

            alice shouldBe bob
            alice.last().status shouldBe HttpStatusCode.TooManyRequests
        }

    @Test
    fun `AC-9 different spellings of one address count as one address`() =
        withServer {
            val spellings =
                listOf(
                    "alice@example.test",
                    "Alice@example.test",
                    " ALICE@EXAMPLE.TEST",
                    "alice@Example.Test",
                    "aLiCe@example.test",
                )
            spellings.forEach { requestLink(it).status shouldBe HttpStatusCode.Accepted }

            requestLink("Alice@Example.Test").status shouldBe HttpStatusCode.TooManyRequests
        }

    @Test
    fun `AC-9 a look-alike address is not counted with the address it resembles`() =
        withServer {
            repeat(5) { requestLink("alice@example.test") }

            requestLink("alicé@example.test").status shouldNotBe HttpStatusCode.TooManyRequests
            requestLink("bob@example.test").status shouldBe HttpStatusCode.Accepted
        }

    @Test
    fun `AC-9 the per-address limit holds for the whole hour`() =
        withServer {
            repeat(5) { requestLink("alice@example.test") }

            clock.advanceBy(Duration.ofMinutes(59))

            requestLink("alice@example.test").status shouldBe HttpStatusCode.TooManyRequests
        }

    @Test
    fun `AC-9 the per-address limit resets after an hour`() =
        withServer {
            repeat(5) { requestLink("alice@example.test") }
            requestLink("alice@example.test").status shouldBe HttpStatusCode.TooManyRequests

            clock.advanceBy(Duration.ofMinutes(61))

            requestLink("alice@example.test").status shouldBe HttpStatusCode.Accepted
            mailer.sent shouldHaveSize 6
        }

    @Test
    fun `AC-9 the per-address limit counts requests from every IP address`() =
        withServer {
            repeat(5) { index -> requestLink("alice@example.test", forwardedFor = "203.0.113.${index + 1}") }

            requestLink("alice@example.test", forwardedFor = "198.51.100.9").status shouldBe
                HttpStatusCode.TooManyRequests
        }

    // ---- AC-9: rate limits per IP address ----

    @Test
    fun `AC-9 the twenty-first request from one IP address within an hour gets 429 and sends no email`() =
        withServer {
            repeat(20) { index ->
                requestLink("person$index@example.test", forwardedFor = "203.0.113.7").status shouldBe
                    HttpStatusCode.Accepted
            }

            requestLink("person20@example.test", forwardedFor = "203.0.113.7").status shouldBe
                HttpStatusCode.TooManyRequests

            mailer.sent shouldHaveSize 20
            linksStoredFor("person20@example.test") shouldBe 0
        }

    @Test
    fun `AC-9 one IP address over its limit does not block another`() =
        withServer {
            repeat(21) { index -> requestLink("person$index@example.test", forwardedFor = "203.0.113.7") }

            requestLink("other@example.test", forwardedFor = "198.51.100.9").status shouldBe HttpStatusCode.Accepted
        }

    @Test
    fun `AC-9 the per-IP limit applies without a forwarded header too`() =
        withServer {
            repeat(20) { index -> requestLink("person$index@example.test") }

            requestLink("person20@example.test").status shouldBe HttpStatusCode.TooManyRequests
        }

    @Test
    fun `AC-9 the per-IP limit resets after an hour`() =
        withServer {
            repeat(21) { index -> requestLink("person$index@example.test", forwardedFor = "203.0.113.7") }

            clock.advanceBy(Duration.ofMinutes(61))

            requestLink("person21@example.test", forwardedFor = "203.0.113.7").status shouldBe HttpStatusCode.Accepted
        }

    @Test
    fun `AC-9 counts the IP the reverse proxy added, so a forged forwarded entry does not dodge the limit`() =
        withServer(TestEnv.forTestDatabase() + ("STOW_LINK_LIMIT_PER_IP" to "2")) {
            requestLink("a@example.test", forwardedFor = "192.0.2.1, 203.0.113.7").status shouldBe
                HttpStatusCode.Accepted
            requestLink("b@example.test", forwardedFor = "192.0.2.2, 203.0.113.7").status shouldBe
                HttpStatusCode.Accepted

            requestLink("c@example.test", forwardedFor = "192.0.2.3, 203.0.113.7").status shouldBe
                HttpStatusCode.TooManyRequests
        }

    // ---- AC-9: limits from config ----

    @Test
    fun `AC-9 the per-address limit comes from config`() =
        withServer(TestEnv.forTestDatabase() + ("STOW_LINK_LIMIT_PER_ADDRESS" to "2")) {
            repeat(2) { requestLink("alice@example.test").status shouldBe HttpStatusCode.Accepted }

            requestLink("alice@example.test").status shouldBe HttpStatusCode.TooManyRequests
            mailer.sent shouldHaveSize 2
        }

    @Test
    fun `AC-9 the per-IP limit comes from config`() =
        withServer(TestEnv.forTestDatabase() + ("STOW_LINK_LIMIT_PER_IP" to "3")) {
            repeat(3) { index -> requestLink("person$index@example.test").status shouldBe HttpStatusCode.Accepted }

            requestLink("person3@example.test").status shouldBe HttpStatusCode.TooManyRequests
            mailer.sent shouldHaveSize 3
        }
}
