package app.stow.client

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Slice 005 T-8 (AC-6, AC-45): how the phone app's parts for the Helpers page are put together. Static checks that
 * need no Android SDK, as [AndroidRemindersShellTest]; that the share sheet opens is seen on a phone.
 *
 * - The Android shell provides a `TextSharer` in its Koin module: `ACTION_SEND` of `text/plain` through
 *   `Intent.createChooser`, with `EXTRA_TEXT` as its only extra. It has the application's context, so the chooser
 *   is started with `FLAG_ACTIVITY_NEW_TASK`.
 * - `App.kt` starts `Helpers`, so what it holds goes when the session ends, whichever page is open.
 */
class HelpersShellTest {
    private val root: File by lazy {
        val start = File(System.getProperty("user.dir")).absoluteFile
        generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private fun codeOf(file: File) =
        file
            .readText()
            .replace(Regex("""/\*[\s\S]*?\*/"""), " ")
            .replace(Regex("""//[^\n]*"""), " ")

    @Test
    fun `AC-6 the Android app shares a text and nothing else through the share sheet`() {
        val sources =
            File(root, "apps/android/src/main")
                .walkTopDown()
                .filter { it.extension == "kt" }
                .map { codeOf(it) }
                .toList()

        val provided = Regex("""single\s*<\s*TextSharer\s*>|\bbind\s+TextSharer::class""")
        assertEquals(1, sources.sumOf { provided.findAll(it).count() }, "a Koin module provides one TextSharer")
        val sharer = sources.filter { "ACTION_SEND" in it }
        assertEquals(1, sharer.size, "one file sends texts")
        listOf("\"text/plain\"", "createChooser", "FLAG_ACTIVITY_NEW_TASK").forEach {
            assertTrue(it in sharer.single(), it)
        }
        val extras = Regex("""\bEXTRA_\w+""").findAll(sharer.single()).map { it.value }.toSet()
        assertEquals(setOf("EXTRA_TEXT"), extras)
    }

    @Test
    fun `AC-45 the app starts Helpers so that its link and code go when the session ends`() {
        val app = codeOf(File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui/App.kt"))

        assertTrue(Regex("""\bhelpers\s*\.\s*start\s*\(""").containsMatchIn(app), "StowApp calls helpers.start")
    }
}
