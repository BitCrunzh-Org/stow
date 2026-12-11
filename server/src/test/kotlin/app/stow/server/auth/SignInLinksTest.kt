package app.stow.server.auth

import app.stow.server.db.Migrations
import app.stow.server.testing.MutableClock
import app.stow.server.testing.TestDatabase
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import org.jetbrains.exposed.v1.jdbc.Database
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-4 (AC-6, ADR-0009): a sign-in link holds a random 256-bit token. The
 * server stores only its hash. It works once, and only within 15 minutes. An
 * expired, used or unknown token gives the same error.
 *
 * Contract assumed here (for the implementer); T-5 builds the redeem route
 * on it:
 * - `app.stow.server.auth.SignInLinks(database: org.jetbrains.exposed.v1.jdbc.Database, clock: java.time.Clock)`.
 * - `fun create(email: String): String` stores a new link for the already
 *   normalised [email] (see `EmailAddresses.normalise`) in `sign_in_tokens`
 *   and returns the raw token: 32 random bytes from a `SecureRandom`,
 *   base64url-encoded without padding (43 characters).
 * - Only `SHA-256(token.toByteArray(UTF_8))` is stored, in
 *   `sign_in_tokens.token_hash`.
 * - `fun consume(token: String): String?` returns the email the link was made
 *   for and marks it used, or null when the token is unknown, garbled,
 *   already used or older than 15 minutes by [clock]. It never throws for
 *   bad input. Using a token is atomic: of two requests racing with the same
 *   token, only one gets the email.
 *
 * State lives in the database, so a second [SignInLinks] on the same database
 * sees the same links. Every test starts from an empty, migrated database.
 */
class SignInLinksTest {
    private val start = Instant.parse("2026-12-15T08:00:00Z")
    private val clock = MutableClock(start)
    private lateinit var links: SignInLinks

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
        links = SignInLinks(Database.connect(TestDatabase.dataSource()), clock)
    }

    private fun sha256(token: String): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(token.toByteArray(Charsets.UTF_8))
    }

    private class StoredLink(
        val tokenHash: ByteArray,
        val email: String,
        val allText: String,
    )

    private fun storedLinks(): List<StoredLink> =
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT * FROM sign_in_tokens").use { rows ->
                    val columns = rows.metaData.columnCount
                    buildList {
                        while (rows.next()) {
                            val text = (1..columns).joinToString("|") { rows.getString(it).orEmpty() }
                            add(StoredLink(rows.getBytes("token_hash"), rows.getString("email"), text))
                        }
                    }
                }
            }
        }

    @Test
    fun `AC-6 a link token is 256 random bits written as 43 base64url characters`() {
        val token = links.create("alice@example.test")

        token shouldMatch Regex("[A-Za-z0-9_-]{43}")
        Base64.getUrlDecoder().decode(token) shouldHaveSize 32
    }

    @Test
    fun `AC-6 every link gets a different token, also for the same address`() {
        val tokens = List(50) { links.create("alice@example.test") }

        tokens.toSet() shouldHaveSize 50
    }

    @Test
    fun `AC-6 the database holds only the SHA-256 hash of the token, never the token itself`() {
        val token = links.create("alice@example.test")

        val stored = storedLinks().single()
        stored.tokenHash shouldBe sha256(token)
        stored.allText shouldNotContain token
        stored.tokenHash shouldNotBe token.toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `AC-6 a link stores the address it was made for`() {
        links.create("alice@example.test")

        storedLinks().single().email shouldBe "alice@example.test"
    }

    @Test
    fun `AC-6 a fresh link gives the address it was made for`() {
        val token = links.create("alice@example.test")

        links.consume(token) shouldBe "alice@example.test"
    }

    @Test
    fun `AC-6 each link gives its own address`() {
        val alice = links.create("alice@example.test")
        val bob = links.create("bob@example.test")

        links.consume(bob) shouldBe "bob@example.test"
        links.consume(alice) shouldBe "alice@example.test"
    }

    @Test
    fun `AC-6 a look-alike address is kept exactly as it was given`() {
        val token = links.create("alicé@example.test")

        links.consume(token) shouldBe "alicé@example.test"
    }

    @Test
    fun `AC-6 a link still works just before 15 minutes have passed`() {
        val token = links.create("alice@example.test")

        clock.advanceBy(Duration.ofMinutes(14).plusSeconds(59))

        links.consume(token) shouldBe "alice@example.test"
    }

    @Test
    fun `AC-6 a link no longer works once 15 minutes have passed`() {
        val token = links.create("alice@example.test")

        clock.advanceBy(Duration.ofMinutes(15).plusSeconds(1))

        links.consume(token) shouldBe null
    }

    @Test
    fun `AC-6 a link works only once`() {
        val token = links.create("alice@example.test")

        links.consume(token) shouldBe "alice@example.test"
        links.consume(token) shouldBe null
    }

    @Test
    fun `AC-6 a link works only once even when two requests use it at the same moment`() {
        val token = links.create("alice@example.test")
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results = pool.invokeAll(List(8) { Callable { links.consume(token) } }).map { it.get() }

            results.filterNotNull() shouldBe listOf("alice@example.test")
        } finally {
            pool.shutdown()
            pool.awaitTermination(10, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `AC-6 an unknown or garbled token does not work and does not fail`() {
        links.create("alice@example.test")

        listOf(
            "",
            " ",
            "not-a-token",
            "A".repeat(43),
            "!".repeat(43),
            "A".repeat(10_000),
            "' OR '1'='1",
        ).forEach { token -> links.consume(token) shouldBe null }
    }

    @Test
    fun `AC-6 the stored hash cannot be used as a token`() {
        links.create("alice@example.test")
        val hash = storedLinks().single().tokenHash

        links.consume(Base64.getUrlEncoder().withoutPadding().encodeToString(hash)) shouldBe null
    }

    @Test
    fun `AC-6 an expired, a used and an unknown token give the same answer`() {
        val expired = links.create("alice@example.test")
        clock.advanceBy(Duration.ofMinutes(16))
        val used = links.create("alice@example.test").also { links.consume(it) }
        val unknown = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })

        listOf(links.consume(expired), links.consume(used), links.consume(unknown)) shouldBe listOf(null, null, null)
    }

    @Test
    fun `AC-6 a link made by one server instance works on another on the same database`() {
        val token = links.create("alice@example.test")
        val other = SignInLinks(Database.connect(TestDatabase.dataSource()), clock)

        other.consume(token) shouldBe "alice@example.test"
        links.consume(token) shouldBe null
    }
}
