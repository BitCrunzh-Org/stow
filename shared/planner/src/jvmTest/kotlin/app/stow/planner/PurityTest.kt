package app.stow.planner

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-11 purity (AC-22): the main source sets of `shared/domain` and
 * `shared/planner` contain no I/O, logging, `Clock.System`, `Random` or
 * platform-specific (`actual`) code (spec 001 AC-22, design §5 and §8,
 * CLAUDE.md "Architecture rules", ADR-0006).
 *
 * This is a static check. It finds the repository root by walking up from the
 * Gradle test working directory to `settings.gradle.kts`, reads every `.kt`
 * file under the two modules' `src/` directories that is not a test source
 * set, drops comments and string literals, and looks for forbidden imports
 * and calls. The scanner is tested on samples too, so a broken scanner cannot
 * pass silently.
 */
class PurityTest {
    private companion object {
        /** Keywords that can follow `actual` or `expect` in a declaration. */
        const val DECLARATION =
            "fun|val|var|class|object|interface|typealias|enum|annotation|data|value|sealed|" +
                "abstract|open|inline|constructor|operator|infix|suspend|external|const|lateinit"
    }

    private val modules = listOf("shared/domain", "shared/planner")

    /** A forbidden pattern and why it is forbidden. */
    private class Rule(
        val why: String,
        val pattern: Regex,
    )

    private val rules =
        listOf(
            Rule("file or stream I/O", Regex("""\bimport\s+(java|javax|kotlin\.io|kotlinx\.io|okio)\.""")),
            Rule("network I/O", Regex("""\bimport\s+(io\.ktor|java\.net|okhttp3)\.""")),
            Rule("database", Regex("""\bimport\s+(java\.sql|org\.jetbrains\.exposed|app\.cash\.sqldelight)\.""")),
            Rule("platform API", Regex("""\bimport\s+(platform|android|androidx|kotlinx\.browser|org\.w3c)\.""")),
            Rule("logging", Regex("""\bimport\s+(org\.slf4j|mu|io\.github\.oshai|co\.touchlab\.kermit)\.""")),
            Rule("logging", Regex("""\b(println|print|readln|readLine|readlnOrNull|NSLog)\s*\(""")),
            Rule("logging", Regex("""\b(System\s*\.\s*(out|err)|console\s*\.|Log\s*\.\s*[dewiv]\s*\()""")),
            Rule("logging", Regex("""\b[Ll]ogger\b""")),
            Rule("file I/O", Regex("""\b(File|Files|Paths|FileSystem|SystemFileSystem)\s*[.(]""")),
            Rule("clock", Regex("""\bClock\s*\.\s*System\b""")),
            Rule("clock", Regex("""\bimport\s+(kotlinx\.datetime\.Clock|kotlin\.time\.(Clock|TimeSource))\b""")),
            Rule("clock", Regex("""\b(TimeSource\s*\.\s*Monotonic|currentTimeMillis|nanoTime)\b""")),
            Rule("randomness", Regex("""\bRandom\b|\bimport\s+kotlin\.random\.|\bUUID\b|\buuid4\b""")),
            Rule("platform-specific code", Regex("""\b(actual|expect)\s+($DECLARATION)\b""")),
        )

    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    /** Every main (non-test) source set directory under the module's `src/`. */
    private fun mainSourceSets(module: String): List<File> {
        val src = File(repoRoot(), "$module/src")
        assertTrue(src.isDirectory, "$src should exist")
        return src
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.endsWith("Test") }
            .sortedBy { it.name }
    }

    private fun mainSources(): List<File> =
        modules.flatMap { mainSourceSets(it) }.flatMap { dir ->
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        }

    /** The source without comments and string or char literals, so only code is checked. */
    private fun codeOnly(source: String): String =
        source
            .replace(Regex("""/\*[\s\S]*?\*/"""), " ")
            .replace(Regex("\"\"\"[\\s\\S]*?\"\"\""), "\"\"")
            .replace(Regex(""""(\\.|[^"\\\n])*""""), "\"\"")
            .replace(Regex("""'(\\.|[^'\\\n])'"""), "' '")
            .replace(Regex("""//[^\n]*"""), " ")

    private fun violations(code: String): List<String> =
        rules.flatMap { rule ->
            rule.pattern
                .findAll(codeOnly(code))
                .map { "${rule.why}: '${it.value.trim()}'" }
                .toList()
        }

    @Test
    fun `AC-22 finds the domain and planner main sources from the test working directory`() {
        val names = mainSources().map { it.name }.toSet()

        assertTrue("Task.kt" in names, "domain sources should be scanned, found $names")
        assertTrue("Planner.kt" in names, "planner sources should be scanned, found $names")
    }

    @Test
    fun `AC-22 domain and planner have no platform-specific main source sets`() {
        modules.forEach { module ->
            val names = mainSourceSets(module).map { it.name }
            assertEquals(listOf("commonMain"), names, "$module may only have commonMain")
        }
    }

    @Test
    fun `AC-22 domain and planner main sources use no IO logging clock Random or actual`() {
        val found =
            mainSources().flatMap { file ->
                violations(file.readText()).map { "${file.relativeTo(repoRoot())}: $it" }
            }

        assertTrue(found.isEmpty(), "forbidden code in pure modules:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-22 the purity scanner catches each forbidden kind of code`() {
        val samples =
            listOf(
                "import java.io.File",
                "import kotlinx.io.files.Path",
                "import io.ktor.client.HttpClient",
                "import org.jetbrains.exposed.sql.Table",
                "import platform.Foundation.NSDate",
                "fun f() { println(task.title) }",
                "val log = Logger(\"planner\")",
                "fun f() = File(\"x\").readText()",
                "val now = Clock.System.now()",
                "import kotlin.time.Clock",
                "val r = Random.nextInt()",
                "import kotlin.random.Random",
                "actual fun today(): Int = 1",
                "internal actual class Platform",
                "expect fun today(): Int",
            )

        samples.forEach { sample ->
            assertTrue(violations(sample).isNotEmpty(), "the scanner should catch: $sample")
        }
    }

    @Test
    fun `AC-22 the purity scanner ignores comments and text`() {
        val clean =
            """
            // The planner never reads Clock.System or Random; println is not used.
            /** No I/O: no File, no Logger, no actual code. */
            val message = "Random tasks are printed with println(x) and Clock.System"
            val actualLoad = expectedLoad + 1
            """.trimIndent()

        assertEquals(emptyList(), violations(clean))
    }
}
