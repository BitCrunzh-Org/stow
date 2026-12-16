package app.stow.ui.week

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-23 the Week view is part of the app (spec 003 AC-30, with AC-21): `StowApp`'s main screen shows the Week
 * screen and the opened day for the Week tab instead of nothing. A static check over `shared/ui`'s main
 * sources outside the `week` package, since the app's wiring needs the real engine and cannot run here.
 */
class WeekWiringTest {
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
            .filter { it.isFile && it.extension == "kt" && "week" !in it.parentFile.name }
            .joinToString("\n") { it.readText() }

    @Test
    fun `AC-30 the Week tab no longer shows nothing`() {
        assertFalse(Regex("""AppViewDto\.WEEK\s*->\s*Unit""").containsMatchIn(appSources()))
    }

    @Test
    fun `AC-30 the app shows the Week screen and an opened day`() {
        val sources = appSources()
        assertTrue(Regex("""\bWeekScreen\s*\(""").containsMatchIn(sources), "the app calls WeekScreen")
        assertTrue(Regex("""\bOpenDayScreen\s*\(""").containsMatchIn(sources), "the app calls OpenDayScreen")
        assertTrue(Regex("""\bWeekFlow\s*\(""").containsMatchIn(sources), "the app makes a WeekFlow")
    }
}
