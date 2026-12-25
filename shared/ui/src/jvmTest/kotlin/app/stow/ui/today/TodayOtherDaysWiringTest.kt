package app.stow.ui.today

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-44 (spec 003 AC-40) "Pressing Today in the menu … also shows today": the main screen hears each press from the
 * shell (`onView`, see `StowShellTest`), and Today's root goes back with `TodayFlow.showToday`. A static check over
 * `shared/ui`'s main sources, since the main screen needs the real engine and cannot run here.
 */
class TodayOtherDaysWiringTest {
    private fun source(path: String): String {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui/$path").readText()
    }

    @Test
    fun `AC-40 the main screen hears the presses in the menu and Today can go back to today`() {
        assertTrue(Regex("""\bonView\s*=""").containsMatchIn(source("App.kt")), "MainScreen passes onView to StowShell")
        assertTrue(Regex("""\bshowToday\b""").containsMatchIn(source("TodayRoot.kt")), "TodayRoot calls showToday")
    }
}
