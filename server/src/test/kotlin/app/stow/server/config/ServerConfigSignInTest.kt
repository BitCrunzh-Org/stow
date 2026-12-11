package app.stow.server.config

import app.stow.server.testing.TestEnv
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test

/**
 * T-4 (AC-2, AC-9, ADR-0009): the sign-in settings come from the environment.
 *
 * Contract assumed here (for the implementer), all optional variables:
 * - `STOW_LINK_LIMIT_PER_ADDRESS` -> `ServerConfig.linkLimitPerAddress: Int`,
 *   link requests per email address per hour, default 5.
 * - `STOW_LINK_LIMIT_PER_IP` -> `ServerConfig.linkLimitPerIp: Int`, link
 *   requests per IP address per hour, default 20.
 * - `STOW_SMTP_SECURITY` -> `ServerConfig.smtpSecurity: SmtpSecurity`
 *   (enum `app.stow.server.config.SmtpSecurity { STARTTLS, TLS, NONE }`),
 *   values `starttls` (default), `tls`, `none`; see `SmtpMailerTest`.
 *
 * A limit must be a whole number of at least 1. An invalid value stops
 * start-up with a [ConfigException] naming the variable (AC-2).
 */
class ServerConfigSignInTest {
    private companion object {
        const val LIMIT_PER_ADDRESS = "STOW_LINK_LIMIT_PER_ADDRESS"
        const val LIMIT_PER_IP = "STOW_LINK_LIMIT_PER_IP"
        const val SMTP_SECURITY = "STOW_SMTP_SECURITY"
    }

    @Test
    fun `AC-9 the link limits default to 5 per address and 20 per IP address`() {
        val config = ServerConfig.fromEnv(TestEnv.valid())

        config.linkLimitPerAddress shouldBe 5
        config.linkLimitPerIp shouldBe 20
    }

    @Test
    fun `AC-9 the link limits are read from the environment`() {
        val config = ServerConfig.fromEnv(TestEnv.valid() + mapOf(LIMIT_PER_ADDRESS to "3", LIMIT_PER_IP to "50"))

        config.linkLimitPerAddress shouldBe 3
        config.linkLimitPerIp shouldBe 50
    }

    @Test
    fun `AC-2 stops with a message naming a link limit variable that is not a positive whole number`() {
        listOf(LIMIT_PER_ADDRESS, LIMIT_PER_IP).forEach { name ->
            listOf("0", "-1", "five", "2.5").forEach { value ->
                val error = shouldThrow<ConfigException> { ServerConfig.fromEnv(TestEnv.valid() + (name to value)) }

                error.message.orEmpty() shouldContain name
            }
        }
    }

    @Test
    fun `AC-5 SMTP requires STARTTLS unless configured otherwise`() {
        ServerConfig.fromEnv(TestEnv.valid()).smtpSecurity shouldBe SmtpSecurity.STARTTLS
    }

    @Test
    fun `AC-2 reads the SMTP security mode from the environment`() {
        mapOf(
            "starttls" to SmtpSecurity.STARTTLS,
            "tls" to SmtpSecurity.TLS,
            "none" to SmtpSecurity.NONE,
        ).forEach { (value, expected) ->
            ServerConfig.fromEnv(TestEnv.valid() + (SMTP_SECURITY to value)).smtpSecurity shouldBe expected
        }
    }

    @Test
    fun `AC-2 stops with a message naming the SMTP security variable when its value is unknown`() {
        val error = shouldThrow<ConfigException> { ServerConfig.fromEnv(TestEnv.valid() + (SMTP_SECURITY to "maybe")) }

        error.message.orEmpty() shouldContain SMTP_SECURITY
    }
}
