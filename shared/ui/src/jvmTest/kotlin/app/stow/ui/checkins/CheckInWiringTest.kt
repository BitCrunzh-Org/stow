package app.stow.ui.checkins

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-10 the check-in cards are part of the app (spec 004 AC-17, AC-18, AC-19; plan 004 "Check-in cards in
 * Today"): the Today view shows `CheckInCards` over a `CheckInFlow`, and Make smaller opens the edit form
 * through `TaskFormFlow.openSmaller`. A static check over `shared/ui`'s main sources outside the `checkins`
 * package, since the app's wiring needs the real engine and cannot run here (as `WeekWiringTest`).
 *
 * Reading chosen: the cards show in the Today view of today only (not in a day opened from the Week view);
 * where in Today they sit is the implementer's choice.
 */
class CheckInWiringTest {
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
            .filter { it.isFile && it.extension == "kt" && it.parentFile.name != "checkins" }
            .joinToString("\n") { it.readText() }

    @Test
    fun `AC-17 AC-18 AC-19 the app shows the check-in cards`() {
        val sources = appSources()
        assertTrue(Regex("""\bCheckInCards\s*\(""").containsMatchIn(sources), "the app calls CheckInCards")
        assertTrue(Regex("""\bCheckInFlow\s*\(""").containsMatchIn(sources), "the app makes a CheckInFlow")
    }

    @Test
    fun `AC-18 Make smaller in the app opens the edit form`() {
        assertTrue(
            Regex("""\.openSmaller\s*\(""").containsMatchIn(appSources()),
            "the app hands Make smaller to TaskFormFlow.openSmaller",
        )
    }
}
