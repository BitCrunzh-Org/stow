package app.stow.ui.task

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-25 the add sheet is part of the app (spec 003 AC-36, with AC-21's plus button and AC-26's empty calendar
 * slot): `StowApp`'s main screen opens the add sheet from the plus button and from an empty slot in Today's
 * calendar (also on a day opened from the Week view), instead of doing nothing. A static check over
 * `shared/ui`'s main sources outside the `task` package, since the app's wiring needs the real engine and
 * cannot run here.
 */
class TaskFormWiringTest {
    private fun uiMain(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui")
    }

    private fun appSources(): String =
        uiMain()
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.parentFile.name != "task" }
            .joinToString("\n") { it.readText() }

    @Test
    fun `AC-36 the plus button no longer does nothing`() {
        assertFalse(Regex("""onAdd\s*=\s*\{\s*}""").containsMatchIn(appSources()))
    }

    @Test
    fun `AC-36 an empty calendar slot no longer does nothing`() {
        val sources = appSources()
        assertFalse(Regex("""TodayRoot\([^)]*\)\s*\{\s*_\s*,\s*_\s*->\s*}""").containsMatchIn(sources))
    }

    @Test
    fun `AC-36 the app shows the add and edit sheet`() {
        val sources = appSources()
        assertTrue(Regex("""\bTaskFormFlow\s*\(""").containsMatchIn(sources), "the app makes a TaskFormFlow")
        assertTrue(Regex("""\bTaskFormScreen\s*\(""").containsMatchIn(sources), "the app calls TaskFormScreen")
        assertTrue(Regex("""\bopenAdd\b""").containsMatchIn(sources), "the plus button opens the add sheet")
        assertTrue(Regex("""\bopenAddAt\b""").containsMatchIn(sources), "an empty slot opens the add sheet")
    }
}
