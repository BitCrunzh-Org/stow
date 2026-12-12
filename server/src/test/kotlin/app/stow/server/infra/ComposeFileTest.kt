package app.stow.server.infra

import app.stow.server.testing.ComposeYaml
import app.stow.server.testing.ComposeYaml.Companion.items
import app.stow.server.testing.ComposeYaml.Companion.scalar
import app.stow.server.testing.RepoFiles
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test

/**
 * T-12 (AC-24; ADR-0010; ADR-0005; design §7): `infra/docker-compose.yml`
 * starts the server, with an optional MariaDB service, behind a Caddy reverse
 * proxy (ADR-0010: "the Ktor server ... and a Caddy reverse proxy", "one
 * Docker Compose file", "an optional MariaDB service for people who don't
 * already run one").
 *
 * *Manual:* `docker compose up` on a machine with Docker gives a healthy
 * `/health`. There is no Docker daemon in the test run, so these tests read
 * the file.
 *
 * Contract assumed here (for the implementer):
 * - Service `stow`: `build.context: ..` (the repository root, as the compose
 *   file lives in `infra/`) and `build.dockerfile: infra/Dockerfile`;
 *   `env_file` names `.env`; a `healthcheck` that calls `/health` on port 8080.
 *   Published ports, if any, are bound to `127.0.0.1` only: the server must be
 *   reached through the reverse proxy, because the per-IP sign-in limit (AC-9)
 *   trusts the rightmost `X-Forwarded-For` entry. A `depends_on` on `mariadb`
 *   must say `required: false`, or Compose refuses to start without the profile.
 * - Service `mariadb`: image `mariadb:11.4` (or `11.4.<patch>`), in at least
 *   one Compose profile (optional), its data in a named volume mounted at
 *   `/var/lib/mysql` and declared under the top-level `volumes`; ports, if any,
 *   bound to `127.0.0.1` only.
 * - Service `caddy`: image `caddy:<pinned version>`, publishes 80 and 443, and
 *   mounts `infra/Caddyfile`, which proxies to `stow:8080`. Whether `caddy` is
 *   behind a profile (for a NAS that already has a reverse proxy) is left open.
 * - No literal passwords: any `*PASSWORD*` setting is empty or a `${...}`
 *   reference (design §8.8).
 */
class ComposeFileTest {
    private val compose by lazy { ComposeYaml(RepoFiles.read(COMPOSE_FILE)) }

    private fun service(name: String): String {
        val block = compose.block("services", name)
        withClue("$COMPOSE_FILE needs a `$name` service") { block.shouldNotBeNull() }
        return block!!
    }

    @Test
    fun `AC-24 the Compose file has the stow, mariadb and caddy services`() {
        val services = compose.keys("services")
        services shouldContain "stow"
        services shouldContain "mariadb"
        services shouldContain "caddy"
    }

    @Test
    fun `AC-24 stow is built from infra Dockerfile with the repository root as context`() {
        service("stow")
        val context = compose.block("services", "stow", "build", "context")
        val dockerfile = compose.block("services", "stow", "build", "dockerfile")
        withClue("stow.build.context must be the repository root") {
            context.shouldNotBeNull()
            scalar(context!!).trimEnd('/') shouldBe ".."
        }
        withClue("stow.build.dockerfile must be infra/Dockerfile (relative to the context)") {
            dockerfile.shouldNotBeNull()
            scalar(dockerfile!!) shouldBe "infra/Dockerfile"
        }
    }

    @Test
    fun `AC-24 stow reads its settings from the env file`() {
        service("stow")
        val envFile = compose.block("services", "stow", "env_file")
        withClue("stow.env_file must name .env") {
            envFile.shouldNotBeNull()
            Regex("""(^|[\s\-:"'/])\.env(["']|\s|$)""").containsMatchIn(envFile!!) shouldBe true
        }
    }

    @Test
    fun `AC-24 stow has a health check on health`() {
        service("stow")
        val healthcheck = compose.block("services", "stow", "healthcheck")
        withClue("stow.healthcheck must call /health on port 8080") {
            healthcheck.shouldNotBeNull()
            healthcheck!! shouldContain "/health"
            healthcheck shouldContain "8080"
        }
    }

    @Test
    fun `AC-24 stow is not published beyond localhost, so only the reverse proxy reaches it`() {
        service("stow")
        assertLocalOnlyPorts("stow")
    }

    @Test
    fun `AC-24 stow starts without the optional MariaDB profile`() {
        val dependsOn = compose.block("services", "stow", "depends_on") ?: return
        if (dependsOn.contains("mariadb")) {
            withClue("a depends_on on the optional mariadb service must say required: false") {
                compose.block("services", "stow", "depends_on", "mariadb").shouldNotBeNull()
                compose.block("services", "stow", "depends_on", "mariadb", "required")?.let(::scalar) shouldBe "false"
            }
        }
    }

    @Test
    fun `AC-24 mariadb is pinned to 11_4`() {
        service("mariadb")
        val image = compose.block("services", "mariadb", "image")
        withClue("mariadb.image must be mariadb:11.4 (ADR-0005)") {
            image.shouldNotBeNull()
            Regex("""^mariadb:11\.4(\.\d+)?$""").matches(scalar(image!!)) shouldBe true
        }
    }

    @Test
    fun `AC-24 mariadb is optional behind a Compose profile`() {
        service("mariadb")
        withClue("mariadb.profiles makes the bundled database optional") {
            mariadbProfiles().shouldNotBeEmpty()
        }
    }

    @Test
    fun `AC-24 mariadb keeps its data in a named volume`() {
        service("mariadb")
        val mounts = compose.block("services", "mariadb", "volumes")?.let(::items).orEmpty()
        val dataMount = mounts.firstOrNull { it.split(':').getOrNull(1) == "/var/lib/mysql" }
        withClue("mariadb.volumes must mount a named volume at /var/lib/mysql") { dataMount.shouldNotBeNull() }
        val volumeName = dataMount!!.substringBefore(':')
        withClue("$volumeName must be a named volume, not a host path") {
            volumeName.startsWith(".") shouldBe false
            volumeName.startsWith("/") shouldBe false
            volumeName.startsWith("$") shouldBe false
        }
        withClue("$volumeName must be declared under the top-level volumes") {
            compose.keys("volumes") shouldContain volumeName
        }
    }

    @Test
    fun `AC-24 mariadb is not published beyond localhost`() {
        service("mariadb")
        assertLocalOnlyPorts("mariadb")
    }

    @Test
    fun `AC-24 caddy is the reverse proxy on ports 80 and 443 with a pinned version`() {
        service("caddy")
        val image = compose.block("services", "caddy", "image")?.let(::scalar)
        withClue("caddy.image must pin a version, e.g. caddy:2.8") {
            image.shouldNotBeNull()
            Regex("""^caddy:\d+(\.\d+)*([-.][\w.-]+)?$""").matches(image!!) shouldBe true
        }
        val ports = compose.block("services", "caddy", "ports")?.let(::items).orEmpty()
        val containerPorts = ports.map { it.substringAfterLast(':').substringBefore('/') }
        containerPorts shouldContain "80"
        containerPorts shouldContain "443"
    }

    @Test
    fun `AC-24 caddy uses the Caddyfile in infra, which proxies to stow`() {
        service("caddy")
        val mounts = compose.block("services", "caddy", "volumes")?.let(::items).orEmpty()
        withClue("caddy.volumes must mount ./Caddyfile") {
            mounts.filter { it.substringBefore(':').removePrefix("./") == "Caddyfile" }.shouldNotBeEmpty()
        }
        val caddyfile = RepoFiles.read("infra/Caddyfile")
        caddyfile shouldContain "reverse_proxy"
        caddyfile shouldContain "stow:8080"
    }

    @Test
    fun `AC-24 the Compose file holds no literal passwords`() {
        val text = RepoFiles.read(COMPOSE_FILE)
        val setting = Regex("""^\s*-?\s*["']?([A-Za-z0-9_]*PASSWORD[A-Za-z0-9_]*)["']?\s*[:=]\s*(.*)$""")
        val literal =
            text.lines().mapNotNull { line ->
                val match = setting.find(line) ?: return@mapNotNull null
                val value = match.groupValues[2].trim().trim('"', '\'')
                line.trim().takeUnless { value.isEmpty() || value.startsWith("\${") }
            }
        withClue("passwords come from .env through \${...} references (design §8.8)") { literal.shouldBeEmpty() }
    }

    private fun assertLocalOnlyPorts(name: String) {
        val ports = compose.block("services", name, "ports") ?: return
        val shortEntries = items(ports).filterNot { it.contains(": ") || it.startsWith("target") }
        for (entry in shortEntries) {
            withClue("$name publishes $entry: bind it to 127.0.0.1 (127.0.0.1:<host>:<container>)") {
                entry.startsWith("127.0.0.1:") shouldBe true
            }
        }
        val targets = Regex("""\btarget\s*:""").findAll(ports).count()
        val localHosts = Regex("""\bhost_ip\s*:\s*["']?127\.0\.0\.1""").findAll(ports).count()
        withClue("every long-syntax port of $name needs host_ip: 127.0.0.1") { localHosts shouldBe targets }
        withClue("$name must not publish a port on all interfaces") { ports.contains("0.0.0.0") shouldNotBe true }
    }

    companion object {
        const val COMPOSE_FILE = "infra/docker-compose.yml"

        /** The profile names of the optional `mariadb` service, for the self-hosting notes test. */
        fun mariadbProfiles(): List<String> =
            ComposeYaml(RepoFiles.read(COMPOSE_FILE))
                .block("services", "mariadb", "profiles")
                ?.let(::items)
                .orEmpty()
    }
}
