package app.stow.client.helper

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Slice 005 T-5: static checks of what the helper's page is built from, read by path as in `PrivacyScanTest`.
 * AC-5: the page keeps nothing in browser storage, so none of its code names any. AC-3: no script is written in
 * the page or comes from another host, as the server's content security policy would stop it.
 */
class HelperWebSourceTest {
    private val storage =
        Regex(
            """\b(localStorage|sessionStorage|indexedDB|cookieStore|serviceWorker|CacheStorage)\b""" +
                """|\bdocument\s*\.\s*cookie\b|\bcaches\s*\.|\bnavigator\s*\.\s*storage\b""",
        )

    private fun codeOnly(source: String): String =
        source
            .replace(Regex("""/\*[\s\S]*?\*/|<!--[\s\S]*?-->"""), " ")
            .replace(Regex("""(?<!:)//[^\n]*"""), " ")

    /** Each main source of what the page is built from, without comments, by its file name. */
    private fun webSources(): List<Pair<String, String>> {
        val root = HelperWebFolder.repoRoot
        val folders = listOf("apps/helper-web/src/wasmJsMain", "shared/ui/src", "shared/client/src")
        val sources =
            folders.flatMap { folder ->
                File(root, folder)
                    .walkTopDown()
                    .filter { it.isFile && it.extension in setOf("kt", "js", "mjs", "html") }
                    .filterNot { "Test/" in it.invariantSeparatorsPath }
                    .toList()
            }
        folders.forEach { folder -> assertTrue(sources.any { it.startsWith(File(root, folder)) }, "none in $folder") }
        return sources.map { it.name to codeOnly(it.readText()) }
    }

    private fun Regex.inWeb() = webSources().flatMap { (file, code) -> findAll(code).map { "$file: ${it.value}" } }

    @Test
    fun `AC-5 no code of the web app uses browser storage or cookies`() {
        assertEquals(emptyList(), storage.inWeb())
    }

    /** Ways to leave something in the tab or its history, or to send it on past [HelperApi] and `PageResources`. */
    private val leaks =
        Regex(
            """\bhistory\s*\.\s*(pushState|replaceState)\s*\((?!null, '', location\.pathname \+ location\.search\))""" +
                """|\bwindow\s*\.\s*(name\s*=|open\b)|\bdocument\s*\.\s*title\s*=|\blocation\s*(\.\s*\w+\s*)?=(?!=)""" +
                """|\b(sendBeacon|XMLHttpRequest|WebSocket|EventSource|BroadcastChannel|SharedWorker|postMessage)\b""",
        )

    @Test
    fun `AC-5 AC-45 no code of the web app puts anything in the history or the title or sends it on its own`() {
        assertEquals(emptyList(), leaks.inWeb())
        val fetches = Regex("""\bfetch\([^)]+\)""").inWeb()
        assertEquals(listOf("PageResources.kt: fetch(address, { cache: 'no-store' })"), fetches)
    }

    @Test
    fun `AC-5 AC-45 the scan for leaks finds them in samples`() {
        listOf(
            "history.pushState(null, '', '#' + title)",
            "history.replaceState({ title }, '', location.pathname + location.search)",
            "window.name = title",
            "document.title = title",
            "location.hash = taskId",
            "navigator.sendBeacon('/x', title)",
        ).forEach { assertTrue(leaks.containsMatchIn(it), it) }
        listOf("history.replaceState(null, '', location.pathname + location.search)", "location.href === address")
            .forEach { assertTrue(!leaks.containsMatchIn(it), it) }
    }

    @Test
    fun `AC-5 the storage scan finds storage in samples`() {
        listOf("window.localStorage.setItem(a, b)", "js(\"document.cookie = 'a'\")", "indexedDB.open('x')")
            .forEach { assertTrue(storage.containsMatchIn(codeOnly(it)), it) }
        assertTrue(!storage.containsMatchIn(codeOnly("// never localStorage\nval cookieText = 1")))
    }

    @Test
    fun `AC-3 the page has no inline script and nothing from another host`() {
        val page = codeOnly(HelperWebFolder.index.readText())
        val scripts = Regex("""<script\b([^>]*)>([\s\S]*?)</script>""").findAll(page).toList()

        assertTrue(scripts.isNotEmpty(), "the page has no script")
        scripts.forEach {
            assertTrue("src=" in it.groupValues[1] && it.groupValues[2].isBlank(), "inline script: ${it.value}")
        }
        val handler = Regex("""<[^>]*\son\w+\s*=|javascript:""", RegexOption.IGNORE_CASE)
        assertTrue(!handler.containsMatchIn(page), "a script in an attribute")
        val addresses = Regex("""\b(?:src|href|action)\s*=\s*["']([^"']*)""").findAll(page).map { it.groupValues[1] }
        val foreign = addresses.filter { it.startsWith("//") || it.startsWith("/") || "://" in it }.toList()
        assertEquals(emptyList(), foreign, "addresses must be relative to the page")
    }

    @Test
    fun `AC-4 the web app opens with the helper app and not with the sample screen`() {
        val main = codeOnly(File(HelperWebFolder.sources, "kotlin/app/stow/helperweb/Main.kt").readText())

        assertTrue("HelperApp(" in main, "Main.kt does not open HelperApp")
        assertTrue("SpikeScreen" !in main, "Main.kt opens the sample screen")
    }

    @Test
    fun `AC-5 the whole page reads its pictures with the reader that keeps nothing`() {
        val main = codeOnly(File(HelperWebFolder.sources, "kotlin/app/stow/helperweb/Main.kt").readText())

        val reader = main.indexOf("LocalResourceReader provides PageResources")
        assertTrue(reader in 0..<main.indexOf("HelperApp("), "HelperApp is not inside the reader PageResources")
    }

    /** What `EmojiFonts` does with the files is in `EmojiFontsTest` in `apps/helper-web`. */
    @Test
    fun `AC-2 the emoji come from the web app's own files and never from another host`() {
        val main = codeOnly(File(HelperWebFolder.sources, "kotlin/app/stow/helperweb/Main.kt").readText())
        assertTrue("fontFallbackUrl = null" in main, "Compose would fetch fonts from another host")
        val emoji = main.indexOf("EmojiFonts()")
        assertTrue(emoji > main.indexOf("LocalResourceReader provides PageResources"), "no EmojiFonts in the reader")

        val files =
            HelperWebFolder.sources
                .walkTopDown()
                .filter { it.isFile }
                .toList()
        val fonts = files.filter { it.extension == "woff2" }
        assertEquals(10, fonts.size, "emoji files: $fonts")
        fonts.forEach { assertEquals("wOF2", it.readBytes().decodeToString(0, 4), "$it") }
        val licence = Regex("SIL OPEN FONT LICENSE Version 1.1", RegexOption.IGNORE_CASE)
        assertTrue(files.any { it.extension == "txt" && licence.containsMatchIn(it.readText()) }, "no licence there")
        val notice = File(HelperWebFolder.repoRoot, "NOTICE").readText()
        listOf("Noto Color Emoji", "SIL Open Font License").forEach { assertTrue(it in notice, "NOTICE: no $it") }
    }

    @Test
    fun `AC-21 the plan's holder follows whether the page is seen`() {
        val main = codeOnly(File(HelperWebFolder.sources, "kotlin/app/stow/helperweb/Main.kt").readText())

        listOf("watchVisibility(", "::onShown", "::onHidden").forEach { assertTrue(it in main, "Main.kt has no $it") }
    }

    @Test
    fun `AC-7 an invitation in the address is given to the app's invitation`() {
        val main = codeOnly(File(HelperWebFolder.sources, "kotlin/app/stow/helperweb/Main.kt").readText())

        listOf("HelperInvitation(", "HelperConnection(", "invitation::open")
            .forEach { assertTrue(it in main, "Main.kt has no $it") }
    }
}

/** Where the web app's own files are. */
internal object HelperWebFolder {
    val repoRoot: File =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile && File(it, "apps/helper-web").isDirectory }

    val sources = File(repoRoot, "apps/helper-web/src/wasmJsMain")
    val resources = File(sources, "resources")
    val index = File(resources, "index.html")
}
