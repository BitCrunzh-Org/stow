package app.stow.server.mail

import app.stow.server.config.ServerConfig
import app.stow.server.testing.SmtpStub
import app.stow.server.testing.TestEnv
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import jakarta.mail.Message.RecipientType
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.junit.jupiter.api.Timeout
import java.util.Properties
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test

/**
 * T-4 (AC-5, plan 002 module `mail`): `SmtpMailer` sends the sign-in email
 * over SMTP with Jakarta Mail (Eclipse Angus), tested once against
 * [SmtpStub], a plain-socket SMTP server written in the test.
 *
 * Contract assumed here (for the implementer):
 * - `app.stow.server.mail.Mailer` is
 *   `interface Mailer { fun send(to: String, subject: String, body: String) }`;
 *   [body] is plain text. `send` blocks until the SMTP server has accepted
 *   the message and throws when it cannot be sent.
 * - `app.stow.server.mail.SmtpMailer(config: ServerConfig) : Mailer` uses
 *   `smtpHost`, `smtpPort`, `smtpUser`, `smtpPassword`, `mailFrom` (envelope
 *   sender and `From`) and `smtpSecurity`.
 * - `ServerConfig.smtpSecurity: app.stow.server.config.SmtpSecurity`
 *   (`STARTTLS`, `TLS`, `NONE`; see `ServerConfigSignInTest`):
 *   - `STARTTLS` (the default) requires STARTTLS: if the server does not
 *     offer it, nothing is sent and `send` throws, so a production server
 *     never sends a sign-in link or the SMTP password in clear text.
 *   - `TLS` is implicit TLS (SMTPS, usually port 465).
 *   - `NONE` is plain SMTP, for a local relay and for this test.
 * - It signs in with `AUTH` using `smtpUser` / `smtpPassword` when the server
 *   offers `AUTH`.
 *
 * The test reads the sent message back with Jakarta Mail's `MimeMessage`, so
 * the body may use any transfer encoding (quoted-printable, base64).
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class SmtpMailerTest {
    private val stub = SmtpStub(user = "mailer-account", password = TestEnv.SMTP_PASSWORD_MARKER)

    private val link = "https://stow.example.test/sign-in?token=AbC-dEf_0123456789AbC-dEf_0123456789AbC-dEf"
    private val subject = "Log ind på Stow"
    private val body = "Hej!\n\nTryk på linket for at logge ind på Stow:\n$link\n\nLinket virker i 15 minutter.\n"

    @AfterTest
    fun stopStub() = stub.close()

    private fun config(
        security: String?,
        overrides: Map<String, String> = emptyMap(),
    ): ServerConfig {
        val env =
            TestEnv.valid() +
                mapOf(
                    TestEnv.SMTP_HOST to stub.host,
                    TestEnv.SMTP_PORT to stub.port.toString(),
                    TestEnv.MAIL_FROM to "stow@example.test",
                ) + overrides
        return ServerConfig.fromEnv(if (security == null) env else env + (SMTP_SECURITY to security))
    }

    private fun plainMailer() = SmtpMailer(config(security = "none"))

    private fun parse(data: String): MimeMessage =
        MimeMessage(Session.getInstance(Properties()), data.toByteArray(Charsets.ISO_8859_1).inputStream())

    private fun Part.text(): String =
        when (val content = content) {
            is String -> content
            is Multipart -> (0 until content.count).joinToString("\n") { content.getBodyPart(it).text() }
            else -> ""
        }

    @Test
    fun `AC-5 SmtpMailer delivers the message to the recipient`() {
        plainMailer().send("alice@example.test", subject, body)

        val message = stub.messages.single()
        message.recipients shouldContainExactly listOf("alice@example.test")
        parse(message.data).getRecipients(RecipientType.TO).map { (it as InternetAddress).address } shouldContainExactly
            listOf("alice@example.test")
    }

    @Test
    fun `AC-5 SmtpMailer sends from the configured sender address`() {
        plainMailer().send("alice@example.test", subject, body)

        val message = stub.messages.single()
        message.mailFrom shouldBe "stow@example.test"
        val from = parse(message.data).from.map { (it as InternetAddress).address }
        from shouldContainExactly listOf("stow@example.test")
    }

    @Test
    fun `AC-5 SmtpMailer sends the subject and a body that holds the sign-in link`() {
        plainMailer().send("alice@example.test", subject, body)

        val parsed = parse(stub.messages.single().data)
        parsed.subject shouldBe subject
        parsed.text() shouldContain link
        parsed.text() shouldContain "Linket virker i 15 minutter."
    }

    @Test
    fun `AC-5 SmtpMailer signs in to the SMTP server with the configured user and password`() {
        plainMailer().send("alice@example.test", subject, body)

        stub.messages.single().authenticatedUser shouldBe "mailer-account"
    }

    @Test
    fun `AC-5 SmtpMailer requires STARTTLS by default and sends nothing when the server does not offer it`() {
        val mailer = SmtpMailer(config(security = null))

        val error = shouldThrowAny { mailer.send("alice@example.test", subject, body) }

        stub.messages.shouldBeEmpty()
        stub.commands.map { it.substringBefore(' ').uppercase() } shouldNotContain "AUTH"
        stub.commands.map { it.substringBefore(' ').uppercase() } shouldNotContain "MAIL"
        val printed = generateSequence(error) { it.cause }.joinToString("\n") { "${it.message}\n$it" }
        printed shouldNotContain TestEnv.SMTP_PASSWORD_MARKER
        printed shouldNotContain link
    }

    @Test
    fun `AC-5 SmtpMailer fails instead of sending when the SMTP server rejects the credentials`() {
        val mailer = SmtpMailer(config(security = "none", mapOf(TestEnv.SMTP_PASSWORD to "wrong-password")))

        shouldThrowAny { mailer.send("alice@example.test", subject, body) }

        stub.messages shouldHaveSize 0
    }

    private companion object {
        const val SMTP_SECURITY = "STOW_SMTP_SECURITY"
    }
}
