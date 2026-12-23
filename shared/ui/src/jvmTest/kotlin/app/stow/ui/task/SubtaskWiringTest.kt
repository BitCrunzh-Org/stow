package app.stow.ui.task

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Spec 006 T-5, ticks, the question and the progress switch are part of the app (AC-9, AC-10, AC-11, AC-12):
 * the app's actions for the task sheet and for Next pass a tick to `tickSubtask` and the answer to the question
 * to `answerDone`, and the view settings' switch goes to `ViewSettingsFlow.setSubtaskProgress`. A static check
 * over the app's roots (the files directly in `shared/ui`'s `app.stow.ui` package: `App.kt`, `TaskSheetRoot.kt`,
 * `SettingsRoot.kt`, …), since the app's wiring needs the real engine and cannot run here (as
 * `CheckInWiringTest`).
 */
class SubtaskWiringTest {
    private fun rootSources(): String {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        val ui = File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui")
        return ui
            .listFiles()
            .orEmpty()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
    }

    private fun count(pattern: String): Int = Regex(pattern).findAll(rootSources()).count()

    @Test
    fun `AC-9 AC-10 a tick in the task sheet and in Next reaches its state holder`() {
        val found = count("""\.tickSubtask\s*\(""")
        assertTrue(found >= 2, "tickSubtask is called $found times; the task sheet and Next each need one")
    }

    @Test
    fun `AC-11 the answer to the question in the task sheet and in Next reaches its state holder`() {
        val found = count("""\.answerDone\s*\(""")
        assertTrue(found >= 2, "answerDone is called $found times; the task sheet and Next each need one")
    }

    @Test
    fun `AC-12 the progress switch in the view settings is saved`() {
        assertTrue(count("""override\s+fun\s+subtaskProgress\s*\(""") >= 1, "the settings' actions report the switch")
        assertTrue(count("""\.setSubtaskProgress\s*\(""") >= 1, "the switch goes to ViewSettingsFlow")
    }
}
