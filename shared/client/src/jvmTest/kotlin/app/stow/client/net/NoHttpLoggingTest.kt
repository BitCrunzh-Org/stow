package app.stow.client.net

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-4 API client, AC-45 part: "the Ktor client logs no bodies or headers".
 * The client installs no Ktor `Logging` plugin, and `shared/client` does not
 * even depend on `ktor-client-logging`. A static scan of the main sources and
 * the build file, like slice 001's `PurityTest`; the scanner is tested on
 * samples so a broken scanner cannot pass silently.
 */
class NoHttpLoggingTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/client").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private fun mainSources(): List<File> =
        File(repoRoot(), "shared/client/src")
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.endsWith("Test") }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    /** Ktor's logging plugin, imported or installed. */
    private val loggingPlugin = Regex("""io\.ktor\.client\.plugins\.logging|\binstall\(\s*Logging\b""")

    /** The logging artifact, as a coordinate or a catalog accessor. */
    private val loggingDependency = Regex("""ktor-client-logging|libs\.ktor\.client\.logging""")

    @Test
    fun `AC-45 the client main sources build a Ktor HttpClient`() {
        val users = mainSources().filter { "HttpClient(" in it.readText() }

        assertTrue(
            users.isNotEmpty(),
            "no main source in shared/client builds an HttpClient, so the scan below would prove nothing",
        )
    }

    @Test
    fun `AC-45 the client installs no Ktor Logging plugin`() {
        val found =
            mainSources().flatMap { file ->
                loggingPlugin.findAll(file.readText()).map { "${file.relativeTo(repoRoot())}: ${it.value}" }.toList()
            }

        assertTrue(found.isEmpty(), "the Ktor client must log no bodies or headers:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-45 the client module does not depend on ktor-client-logging`() {
        val script = File(repoRoot(), "shared/client/build.gradle.kts").readText()

        assertFalse(loggingDependency.containsMatchIn(script), "shared/client depends on Ktor's logging artifact")
    }

    @Test
    fun `AC-45 the logging scanner catches the plugin import and install`() {
        assertTrue(loggingPlugin.containsMatchIn("import io.ktor.client.plugins.logging.Logging"))
        assertTrue(loggingPlugin.containsMatchIn("import io.ktor.client.plugins.logging.*"))
        assertTrue(loggingPlugin.containsMatchIn("    install(Logging) { level = LogLevel.ALL }"))
        assertTrue(loggingDependency.containsMatchIn("implementation(libs.ktor.client.logging)"))
        assertTrue(loggingDependency.containsMatchIn("implementation(\"io.ktor:ktor-client-logging:3.6.2\")"))
        val negotiation = "import io.ktor.client.plugins.contentnegotiation.ContentNegotiation"
        assertFalse(loggingPlugin.containsMatchIn(negotiation))
        assertFalse(loggingPlugin.containsMatchIn("install(ContentNegotiation) { json(StowJson) }"))
    }
}
