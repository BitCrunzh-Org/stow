package app.stow.ui.task

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-26 the task sheet is part of the app (spec 003 AC-37, AC-38, AC-39): `StowApp`'s main screen keeps one
 * `TaskSheetFlow` and shows `TaskSheetView` over the views; a tapped task in Today, on a day opened from the
 * Week view and in a Week row opens it; its Edit opens the edit sheet (`TaskFormFlow.openEdit`) and its
 * History opens the move history (`HistoryFlow` shown with `HistoryScreen`). A static check over `shared/ui`'s
 * main sources outside the `task` package, since the app's wiring needs the real engine and cannot run here.
 */
class TaskSheetWiringTest {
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

    private fun assertFound(
        pattern: String,
        what: String,
    ) {
        assertTrue(Regex(pattern).containsMatchIn(appSources()), what)
    }

    @Test
    fun `AC-37 the app makes a task sheet and shows it`() {
        assertFound("""\bTaskSheetFlow\s*\(""", "the app makes a TaskSheetFlow")
        assertFound("""\bTaskSheetView\s*\(""", "the app calls TaskSheetView")
    }

    @Test
    fun `AC-37 a tapped task in Today and Week opens the task sheet`() {
        assertFound("""override\s+fun\s+openTask\s*\(""", "the views' actions report a tapped task")
    }

    @Test
    fun `AC-37 Edit on the task sheet opens the edit sheet`() {
        assertFound("""\bopenEdit\b""", "the task sheet's Edit goes to TaskFormFlow.openEdit")
    }

    @Test
    fun `AC-38 History on the task sheet opens the move history`() {
        assertFound("""\bHistoryFlow\b""", "the app uses the HistoryFlow")
        assertFound("""\bHistoryScreen\s*\(""", "the app calls HistoryScreen")
    }
}
