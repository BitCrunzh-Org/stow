package app.stow.server.mail

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test

/**
 * Spec 005 T-22, first part, AC-38 and AC-43: the words of the email about alerts.
 *
 * Contract assumed here (for the implementer), in `app.stow.server.mail`, loaded from `resources/mail/` and checked at
 * start-up as [SignInMail]:
 *
 *     class HelperAlertMail {
 *         fun subject(nickname: String): String   // "Noget i Almas plan har måske brug for dig"
 *         fun body(nickname: String, link: String): String
 *         companion object { fun load(): HelperAlertMail }
 *     }
 *
 * The body has the same sentence, with a full stop, and [LINK] on a line of its own. Besides them it may have only
 * "Hej" and "Hilsen Stow", as the sign-in email has.
 *
 * Reading: the wording rule is the one the helper's Plan heading already has. A nickname that ends in s, x or z, in
 * small or capital letters, gets an apostrophe alone, and every other one gets an s.
 */
class HelperAlertMailTest {
    private companion object {
        const val LINK = "https://stow.example.test/helper"
    }

    private val mail = HelperAlertMail.load()

    private fun linesOf(nickname: String): List<String> =
        mail
            .body(nickname, LINK)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    @Test
    fun `AC-38 the email says that something may need the helper with a link and nothing else`() {
        mail.subject("Alma") shouldBe "Noget i Almas plan har måske brug for dig"
        val lines = linesOf("Alma")
        lines.filterNot { it in setOf("Hej", "Hilsen Stow") } shouldBe
            listOf("Noget i Almas plan har måske brug for dig.", LINK)
    }

    @Test
    fun `AC-38 AC-43 the nickname is in the genitive as Danish writes it`() {
        val genitives =
            mapOf(
                "Alma" to "Almas",
                "Zoé" to "Zoés",
                "Bo 2" to "Bo 2s",
                "Lars" to "Lars'",
                "Max" to "Max'",
                "Franz" to "Franz'",
                "LARS" to "LARS'",
            )

        genitives.forEach { (nickname, genitive) ->
            withClue(nickname) {
                mail.subject(nickname) shouldBe "Noget i $genitive plan har måske brug for dig"
                mail.body(nickname, LINK) shouldContain "Noget i $genitive plan har måske brug for dig."
            }
        }
    }

    /** A user chooses their nickname, so it must not be taken for a part of the template. */
    @Test
    fun `AC-38 a nickname that looks like a placeholder is only text`() {
        listOf("{link}", "{nickname}", "{name}", "\$1", "%s").forEach { nickname ->
            withClue(nickname) {
                val own = if (nickname.endsWith("s")) "$nickname'" else "${nickname}s"
                val sentence = "Noget i $own plan har måske brug for dig"
                mail.subject(nickname) shouldBe sentence
                linesOf(nickname) shouldContainAllOf listOf("$sentence.", LINK)
            }
        }
    }

    private infix fun List<String>.shouldContainAllOf(expected: List<String>) {
        filter { it in expected } shouldBe expected
    }
}
