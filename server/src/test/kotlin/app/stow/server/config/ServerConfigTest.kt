package app.stow.server.config

import app.stow.server.testing.TestEnv
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlin.test.Test

/**
 * T-1 (AC-2, design §8.8, ADR-0010): the server reads all configuration from
 * environment variables. A missing required value stops start-up with a
 * message naming the variable, and a secret's value is never printed.
 *
 * Tests pass the environment as a map, so the real environment is not touched.
 * The sign-up setting (AC-11) waits for open question #45 and is not tested here.
 */
class ServerConfigTest {
    private val secrets = listOf(TestEnv.DB_PASSWORD_MARKER, TestEnv.SMTP_PASSWORD_MARKER)

    /** Everything a failure could print: the message, the exception's text and its causes. */
    private fun printed(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }
        return chain.joinToString("\n") { "${it.message}\n$it" }
    }

    @Test
    fun `AC-2 reads the database settings from the environment`() {
        val config = ServerConfig.fromEnv(TestEnv.valid())

        config.databaseUrl shouldBe "jdbc:mariadb://db.example.test:3306/stow"
        config.databaseUser shouldBe "stow_app"
        config.databasePassword shouldBe TestEnv.DB_PASSWORD_MARKER
    }

    @Test
    fun `AC-2 reads the mail settings from the environment`() {
        val config = ServerConfig.fromEnv(TestEnv.valid())

        config.smtpHost shouldBe "smtp.example.test"
        config.smtpPort shouldBe 587
        config.smtpUser shouldBe "mailer-account"
        config.smtpPassword shouldBe TestEnv.SMTP_PASSWORD_MARKER
        config.mailFrom shouldBe "stow@example.test"
    }

    @Test
    fun `AC-2 reads the public base URL from the environment`() {
        ServerConfig.fromEnv(TestEnv.valid()).publicBaseUrl shouldBe "https://stow.example.test"
    }

    @Test
    fun `AC-2 ignores unrelated environment variables`() {
        val env = TestEnv.valid() + mapOf("PATH" to "/usr/bin", "HOME" to "/home/stow")

        ServerConfig.fromEnv(env).toString() shouldBe ServerConfig.fromEnv(TestEnv.valid()).toString()
    }

    @Test
    fun `AC-2 stops with a message naming each required variable that is missing`() {
        TestEnv.REQUIRED.forEach { name ->
            val error = shouldThrow<ConfigException> { ServerConfig.fromEnv(TestEnv.valid() - name) }

            error.message.orEmpty() shouldContain name
        }
    }

    @Test
    fun `AC-2 treats an empty required variable as missing`() {
        TestEnv.REQUIRED.forEach { name ->
            val error = shouldThrow<ConfigException> { ServerConfig.fromEnv(TestEnv.valid() + (name to "  ")) }

            error.message.orEmpty() shouldContain name
        }
    }

    @Test
    fun `AC-2 stops with a message naming the SMTP port variable when the port is not a number`() {
        val error =
            shouldThrow<ConfigException> {
                ServerConfig.fromEnv(TestEnv.valid() + (TestEnv.SMTP_PORT to "submission"))
            }

        error.message.orEmpty() shouldContain TestEnv.SMTP_PORT
    }

    @Test
    fun `AC-2 never prints a secret value when another variable is missing`() {
        (TestEnv.REQUIRED - TestEnv.DB_PASSWORD - TestEnv.SMTP_PASSWORD).forEach { name ->
            val error = shouldThrow<ConfigException> { ServerConfig.fromEnv(TestEnv.valid() - name) }

            secrets.forEach { secret -> printed(error) shouldNotContain secret }
        }
    }

    @Test
    fun `AC-2 never prints a secret value when a value is invalid`() {
        val error =
            shouldThrow<ConfigException> {
                ServerConfig.fromEnv(TestEnv.valid() + (TestEnv.SMTP_PORT to "submission"))
            }

        secrets.forEach { secret -> printed(error) shouldNotContain secret }
    }

    @Test
    fun `AC-2 never prints the other secret when one password is missing`() {
        val noDbPassword = shouldThrow<ConfigException> { ServerConfig.fromEnv(TestEnv.valid() - TestEnv.DB_PASSWORD) }
        val noSmtpPassword =
            shouldThrow<ConfigException> { ServerConfig.fromEnv(TestEnv.valid() - TestEnv.SMTP_PASSWORD) }

        printed(noDbPassword) shouldNotContain TestEnv.SMTP_PASSWORD_MARKER
        printed(noSmtpPassword) shouldNotContain TestEnv.DB_PASSWORD_MARKER
    }

    @Test
    fun `AC-2 masks secret values when the configuration is printed`() {
        val printed = ServerConfig.fromEnv(TestEnv.valid()).toString()

        secrets.forEach { secret -> printed shouldNotContain secret }
    }
}
