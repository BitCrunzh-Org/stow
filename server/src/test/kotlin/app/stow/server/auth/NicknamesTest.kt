package app.stow.server.auth

import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * T-5 (AC-7, AC-10; design §8.1): the rule for a nickname, used both when an
 * account is created and when the nickname is changed.
 *
 * Contract assumed here (for the implementer): `object Nicknames` in
 * `app.stow.server.auth` with `const val MAX_LENGTH = 40` and
 * `fun normalise(raw: String): String?`, like [EmailAddresses]. It returns the
 * nickname trimmed of leading and trailing whitespace, or null when the
 * trimmed text is empty, longer than [Nicknames.MAX_LENGTH] Unicode code
 * points, or holds a control character (Unicode category Cc: C0, DEL, C1).
 */
class NicknamesTest {
    @Test
    fun `AC-7 a plain nickname is kept as it is`() {
        Nicknames.normalise("Alice") shouldBe "Alice"
    }

    @Test
    fun `AC-7 leading and trailing whitespace is trimmed`() {
        Nicknames.normalise("  Alice \t") shouldBe "Alice"
    }

    @Test
    fun `AC-7 spaces inside a nickname are kept`() {
        Nicknames.normalise("Mor Hansen") shouldBe "Mor Hansen"
    }

    @Test
    fun `AC-7 Danish letters and emoji are allowed`() {
        Nicknames.normalise("Søren Ærø Åse 🌱") shouldBe "Søren Ærø Åse 🌱"
    }

    @Test
    fun `AC-7 an empty or blank nickname is rejected`() {
        listOf("", " ", "   \t ").forEach { raw ->
            withClue("'$raw'") { Nicknames.normalise(raw).shouldBeNull() }
        }
    }

    @Test
    fun `AC-7 the longest allowed nickname is 40 characters`() {
        Nicknames.MAX_LENGTH shouldBe 40
        Nicknames.normalise("a".repeat(40)) shouldBe "a".repeat(40)
        Nicknames.normalise("a".repeat(41)).shouldBeNull()
    }

    @Test
    fun `AC-7 the length is counted after trimming`() {
        val padded = "  " + "a".repeat(40) + "  "

        Nicknames.normalise(padded) shouldBe "a".repeat(40)
    }

    @Test
    fun `AC-7 the length counts characters, so 40 emoji are allowed and 41 are not`() {
        val emoji = "🌱"

        Nicknames.normalise(emoji.repeat(40)) shouldBe emoji.repeat(40)
        Nicknames.normalise(emoji.repeat(41)).shouldBeNull()
    }

    @Test
    fun `AC-7 a nickname with a control character is rejected`() {
        listOf("Ali\u0000ce", "Ali\nce", "Ali\rce", "Ali\tce", "Ali\u001bce", "Ali\u007fce", "Ali\u0085ce")
            .forEach { raw ->
                withClue(raw.map { it.code }) { Nicknames.normalise(raw).shouldBeNull() }
            }
    }
}
