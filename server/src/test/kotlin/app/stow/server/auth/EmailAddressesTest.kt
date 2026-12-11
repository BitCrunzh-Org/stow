package app.stow.server.auth

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.util.Locale
import kotlin.test.Test

/**
 * T-4 (AC-5, AC-9, AC-11): email addresses are normalised (trimmed and
 * lower-cased) before they are stored or compared, so `Alice@Example.TEST`
 * and `alice@example.test` are one address for sign-in links and rate
 * limits. Nothing else is folded: the schema compares addresses with
 * `utf8mb4_bin`, so a look-alike address never matches another one.
 *
 * Contract assumed here (for the implementer):
 * `app.stow.server.auth.EmailAddresses.normalise(raw: String): String?`
 * returns the normalised address, or null when [raw] is not a usable address.
 *
 * Usable means: after trimming, exactly one `@` with a non-empty part on both
 * sides, a domain with a dot, no whitespace or control characters anywhere,
 * and at most 254 characters (the `accounts.email` column). Whether non-ASCII
 * addresses are accepted is left open; they are never folded to ASCII.
 */
class EmailAddressesTest {
    @Test
    fun `AC-5 keeps a plain lower-case address as it is`() {
        EmailAddresses.normalise("alice@example.test") shouldBe "alice@example.test"
    }

    @Test
    fun `AC-5 trims and lower-cases an address`() {
        EmailAddresses.normalise("  Alice.Smith+Stow@Example.TEST \n") shouldBe "alice.smith+stow@example.test"
    }

    @Test
    fun `AC-5 lower-cases the same way whatever the server's locale is`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))

            EmailAddresses.normalise("ILSE@EXAMPLE.TEST") shouldBe "ilse@example.test"
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `AC-5 never turns a look-alike address into another address`() {
        listOf("alicé@example.test", "alıce@example.test", "ａlice@example.test").forEach { lookAlike ->
            withClue(lookAlike) {
                EmailAddresses.normalise(lookAlike) shouldNotBe "alice@example.test"
            }
        }
    }

    @Test
    fun `AC-5 rejects text that is not an email address`() {
        listOf(
            "",
            "   ",
            "alice",
            "alice@",
            "@example.test",
            "alice@example",
            "alice@@example.test",
            "alice@bob@example.test",
            "alice smith@example.test",
            "alice@exa mple.test",
        ).forEach { raw ->
            withClue("'$raw'") { EmailAddresses.normalise(raw) shouldBe null }
        }
    }

    @Test
    fun `AC-5 rejects an address with line breaks or control characters so no mail header can be injected`() {
        listOf(
            "alice@example.test\r\nBcc: mallory@example.test",
            "alice@example.test\nBcc: mallory@example.test",
            "alice\u0000@example.test",
            "alice@example.test\u0007x",
        ).forEach { raw ->
            withClue(raw.replace("\r", "\\r").replace("\n", "\\n")) { EmailAddresses.normalise(raw) shouldBe null }
        }
    }

    @Test
    fun `AC-5 rejects an address longer than 254 characters`() {
        val domain = List(4) { "d".repeat(59) }.joinToString(".") + ".test"
        val longest = "alice1234@$domain"
        val tooLong = "alice12345@$domain"

        longest.length shouldBe 254
        EmailAddresses.normalise(longest) shouldBe longest
        EmailAddresses.normalise(tooLong) shouldBe null
    }
}
