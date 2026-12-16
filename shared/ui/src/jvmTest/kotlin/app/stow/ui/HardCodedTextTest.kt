package app.stow.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-16 text in resources (AC-42, AC-43): user-facing text lives in Compose
 * resources, Danish first, so `values/strings.xml` (the default language) is
 * the Danish file, and no screen in `shared/ui`'s main source sets passes a
 * string literal as shown text or as a screen reader label.
 *
 * A static check like slice 001's purity test: it reads every `.kt` file under
 * `shared/ui/src/<set>Main/`, drops comments, and looks for `Text("…")`,
 * `BasicText("…")`, `text = "…"` and `contentDescription = "…"`. The scanner
 * is tested on samples too, so a broken scanner cannot pass silently.
 */
class HardCodedTextTest {
    private val rules =
        listOf(
            Regex("""\b(Text|BasicText)\s*\(\s*"[^"]"""),
            Regex("""\b(text|contentDescription|label)\s*=\s*"[^"]"""),
        )

    private fun moduleDir(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/ui")
    }

    private fun withoutComments(source: String): String =
        source
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("""//[^\n]*"""), "")

    private fun findings(source: String): List<String> {
        val code = withoutComments(source)
        return rules.flatMap { rule -> rule.findAll(code).map { it.value }.toList() }
    }

    private fun mainSources(): List<File> =
        File(moduleDir(), "src")
            .listFiles { dir -> dir.isDirectory && dir.name.endsWith("Main") }
            .orEmpty()
            .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    @Test
    fun `AC-42 the scanner finds hard-coded text in samples`() {
        assertEquals(1, findings("""Text("Næste")""").size)
        assertEquals(1, findings("""BasicText( "I dag" )""").size)
        assertEquals(1, findings("""Text(text = "Uge")""").size)
        assertEquals(1, findings("""Icon(icon, contentDescription = "Tilføj")""").size)
        assertEquals(0, findings("""Text(stringResource(Res.string.next))""").size)
        assertEquals(0, findings("""Modifier.testTag("bottom-bar")""").size)
        assertEquals(0, findings("""// Text("in a comment")""").size)
    }

    @Test
    fun `AC-42 the Danish strings are the default resources of the ui module`() {
        val strings = File(moduleDir(), "src/commonMain/composeResources/values/strings.xml")
        assertTrue(strings.isFile, "missing $strings")
        assertTrue("<string " in strings.readText(), "$strings holds no strings")
    }

    @Test
    fun `AC-42 no screen holds a hard-coded user-facing string`() {
        val sources = mainSources()
        assertTrue(sources.isNotEmpty(), "shared/ui has no main sources to check")
        val found =
            sources.flatMap { file -> findings(file.readText()).map { "${file.relativeTo(moduleDir())}: $it" } }
        assertTrue(found.isEmpty(), "hard-coded user-facing text, move it to strings.xml:\n" + found.joinToString("\n"))
    }
}
