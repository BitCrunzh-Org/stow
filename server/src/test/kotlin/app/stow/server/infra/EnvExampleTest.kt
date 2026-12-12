package app.stow.server.infra

import app.stow.server.config.ServerConfig
import app.stow.server.testing.DockerfileModel
import app.stow.server.testing.RepoFiles
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * T-12 (AC-24, AC-2; design §8.8): `infra/.env.example` is the template for the
 * `.env` file the Compose file reads. It lists every setting and holds no secrets.
 *
 * Contract assumed here (for the implementer):
 * - Lines are `KEY=value`; a setting may also be listed commented out
 *   (`# KEY=value`), for optional ones.
 * - Every `STOW_…` variable named anywhere in `server/src/main` (Kotlin and
 *   resources, so `ServerConfig` and `logback.xml`) is listed, so adding a
 *   variable without updating the example fails this test. That includes
 *   `STOW_LOG_DIR`; when it is set (not commented out), its value is the one
 *   the Dockerfile sets, so a copied example cannot point the logs at a
 *   directory the non-root user cannot write.
 * - Every `${VAR}` the Compose file uses and every `{$VAR}` the Caddyfile uses
 *   is listed too.
 * - Every setting whose name contains PASSWORD, SECRET or TOKEN is empty or an
 *   obvious placeholder (contains `change`, `replace` or `example`, or is in
 *   `<angle brackets>`). No value carries a password in a URL query.
 * - With only the secrets filled in, the example's settings are accepted by
 *   `ServerConfig.fromEnv` (AC-2), so the template is complete and valid.
 */
class EnvExampleTest {
    private val entries by lazy { parse(RepoFiles.read(ENV_EXAMPLE)) }
    private val active by lazy { entries.filterNot { it.commented }.associate { it.key to it.value } }
    private val listed by lazy { entries.map { it.key }.toSet() }

    @Test
    fun `AC-24 the env example lists every variable the server reads`() {
        val variables = RepoFiles.serverEnvironmentVariables()
        withClue("found no STOW_ variables in server/src/main; the scan is broken") {
            variables.shouldNotBeEmpty()
        }
        withClue("variables the server reads but $ENV_EXAMPLE does not list") {
            (variables - listed).shouldBeEmpty()
        }
    }

    @Test
    fun `AC-24 the env example lists the log directory`() {
        listed shouldContain "STOW_LOG_DIR"
    }

    @Test
    fun `AC-24 the env example log directory matches the image`() {
        val value = active["STOW_LOG_DIR"] ?: return
        val image = DockerfileModel(RepoFiles.read(DockerfileTest.DOCKERFILE))
        val dockerLogDir = DockerfileTest.logDirOf(image.finalStage)
        withClue("STOW_LOG_DIR in $ENV_EXAMPLE must match ENV STOW_LOG_DIR in the Dockerfile") {
            value shouldBe dockerLogDir
        }
    }

    @Test
    fun `AC-24 the env example lists every variable the Compose file and Caddyfile use`() {
        val compose = RepoFiles.read(ComposeFileTest.COMPOSE_FILE)
        val caddyfile =
            RepoFiles
                .file("infra/Caddyfile")
                .takeIf { it.isFile }
                ?.readText()
                .orEmpty()
        val used =
            Regex("""\$\{([A-Za-z_][A-Za-z0-9_]*)""").findAll(compose).map { it.groupValues[1] }.toSet() +
                Regex("""\{\$([A-Za-z_][A-Za-z0-9_]*)""").findAll(caddyfile).map { it.groupValues[1] }.toSet()
        withClue("variables used by Compose or Caddy but not listed in $ENV_EXAMPLE") {
            (used - listed).shouldBeEmpty()
        }
    }

    @Test
    fun `AC-24 the env example holds no secret values`() {
        val filled =
            entries
                .filter { SECRET_NAME.containsMatchIn(it.key) }
                .filterNot { it.value.isEmpty() || isPlaceholder(it.value) }
                .map { it.key }
        withClue("secret settings must be empty or an obvious placeholder (design §8.8)") {
            filled.shouldBeEmpty()
        }
    }

    @Test
    fun `AC-24 the env example puts no password in a URL`() {
        val inUrls = entries.filter { Regex("password=", RegexOption.IGNORE_CASE).containsMatchIn(it.value) }
        withClue("credentials go in their own settings, not in URLs") { inUrls.map { it.key }.shouldBeEmpty() }
    }

    @Test
    fun `AC-24 the env example is accepted by ServerConfig once the secrets are filled in`() {
        val env =
            active.mapValues { (key, value) ->
                val unset = value.isEmpty() || isPlaceholder(value)
                if (SECRET_NAME.containsMatchIn(key) && unset) "filled-in-secret" else value
            }
        ServerConfig.fromEnv(env)
    }

    @Test
    fun `AC-24 git ignores the real env file but keeps the example`() {
        val ignored = RepoFiles.read(".gitignore").lines().map { it.trim() }
        withClue(".gitignore must ignore .env files (design §8.8)") { ignored shouldContain ".env" }
        withClue(".gitignore must keep .env.example") { ignored shouldContain "!.env.example" }
    }

    data class Entry(
        val key: String,
        val value: String,
        val commented: Boolean,
    )

    companion object {
        const val ENV_EXAMPLE = "infra/.env.example"
        private val SECRET_NAME = Regex("PASSWORD|SECRET|TOKEN")
        private val LINE = Regex("""^(#\s*)?([A-Z][A-Z0-9_]*)=(.*)$""")

        fun parse(text: String): List<Entry> =
            text.lines().mapNotNull { raw ->
                val match = LINE.find(raw.trim()) ?: return@mapNotNull null
                Entry(
                    key = match.groupValues[2],
                    value = match.groupValues[3].trim().trim('"', '\''),
                    commented = match.groupValues[1].isNotEmpty(),
                )
            }

        fun isPlaceholder(value: String): Boolean {
            val lower = value.lowercase()
            return listOf("change", "replace", "example").any { it in lower } ||
                (value.startsWith("<") && value.endsWith(">"))
        }
    }
}
