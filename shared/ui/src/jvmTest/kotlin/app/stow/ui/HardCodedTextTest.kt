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
 *
 * T-29 (AC-42) widens the check to every screen: the Android shell's main sources too (`apps/android/src/main`,
 * read by path, so it runs without an Android SDK), and more places a shown string can hide: `title`,
 * `placeholder`, `stateDescription`, `onClickLabel`/`onLongClickLabel`, a screen reader custom action's label
 * (`CustomAccessibilityAction("…")`), `AnnotatedString("…")` and `append("…")` in `buildAnnotatedString`. The
 * Android manifest's labels point to string resources.
 */
class HardCodedTextTest {
    private val rules =
        listOf(
            Regex("""\b(Text|BasicText)\s*\(\s*"[^"]"""),
            Regex("""\b(text|contentDescription|label)\s*=\s*"[^"]"""),
            Regex("""\b(title|placeholder|stateDescription|onClickLabel|onLongClickLabel)\s*=\s*"[^"]"""),
            Regex("""\b(CustomAccessibilityAction|AnnotatedString)\s*\(\s*"[^"]"""),
            Regex("""\bappend\s*\(\s*"[^"\s]{2,}"""),
        )

    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private fun moduleDir(): File = File(repoRoot(), "shared/ui")

    private val androidApp by lazy { File(repoRoot(), "apps/android") }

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

    @Test
    fun `AC-42 the scanner finds text in titles placeholders and screen reader actions`() {
        assertEquals(1, findings("""TopAppBar(title = "Indstillinger")""").size)
        assertEquals(1, findings("""OutlinedTextField(value, onChange, placeholder = "Fx opvask")""").size)
        assertEquals(1, findings("""Modifier.semantics { stateDescription = "Valgt" }""").size)
        assertEquals(1, findings("""Modifier.clickable(onClickLabel = "Åbn") { }""").size)
        assertEquals(1, findings("""CustomAccessibilityAction("Udsæt") { true }""").size)
        assertEquals(1, findings("""CustomAccessibilityAction(label = "Flyt") { true }""").size)
        assertEquals(1, findings("""AnnotatedString("Færdig")""").size)
        assertEquals(1, findings("""buildAnnotatedString { append("Næste: ") }""").size)
        assertEquals(0, findings("""buildAnnotatedString { append(" ") }""").size)
        assertEquals(0, findings("""CustomAccessibilityAction(postponeLabel) { true }""").size)
        assertEquals(0, findings("""TopAppBar(title = { Text(stringResource(Res.string.settings)) })""").size)
    }

    @Test
    fun `AC-42 no screen in the Android shell holds a hard-coded user-facing string`() {
        val main = File(androidApp, "src/main")
        assertTrue(main.isDirectory, "missing $main")
        val sources = main.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()
        assertTrue(sources.isNotEmpty(), "apps/android has no main sources to check")

        val found = sources.flatMap { file -> findings(file.readText()).map { "${file.relativeTo(repoRoot())}: $it" } }

        assertTrue(found.isEmpty(), "hard-coded user-facing text in the Android shell:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-42 the Android manifest takes its labels from string resources`() {
        val manifests =
            File(androidApp, "src")
                .listFiles()
                .orEmpty()
                .map { File(it, "AndroidManifest.xml") }
                .filter { it.isFile }
        assertTrue(manifests.isNotEmpty(), "apps/android has no manifest")
        val label = Regex("""android:(label|description)\s*=\s*"([^"]*)"""")

        val found =
            manifests.flatMap { manifest ->
                label
                    .findAll(manifest.readText())
                    .filterNot { it.groupValues[2].startsWith("@string/") }
                    .map { "${manifest.relativeTo(repoRoot())}: ${it.value}" }
                    .toList()
            }

        assertTrue(found.isEmpty(), "manifest labels written in the manifest:\n" + found.joinToString("\n"))
    }
}
