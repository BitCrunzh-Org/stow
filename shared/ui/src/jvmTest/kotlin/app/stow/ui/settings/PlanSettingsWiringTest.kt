package app.stow.ui.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-28 part 1 the plan settings are part of the app (spec 003 AC-41, AC-50): the settings screen's plan
 * settings run on one `PlanSettingsFlow(engine.plan, engine::enqueue)`, so each change goes through the queue
 * and the views show it at once; and busy titles are task text, so nothing in the settings package logs
 * (design §8 rule 6). Static checks over `shared/ui`'s main sources, since the app's wiring needs the real
 * engine and cannot run here.
 */
class PlanSettingsWiringTest {
    private val logCalls = Regex("""\b(println|print|Napier|Logger|logger|Log\.[a-z])\b\s*[.(]""")

    private fun uiMain(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui")
    }

    private fun sources(inSettings: Boolean): List<File> =
        uiMain()
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && (it.parentFile.name == "settings") == inSettings }
            .toList()

    @Test
    fun `AC-41 the plan settings are changed through the sync queue over the shown plan`() {
        val app = sources(inSettings = false).joinToString("\n") { it.readText() }

        val wired = Regex("""\bPlanSettingsFlow\s*\(\s*engine\.plan\s*,\s*engine::enqueue\s*\)""")
        assertTrue(wired.containsMatchIn(app), "the app makes PlanSettingsFlow(engine.plan, engine::enqueue)")
    }

    @Test
    fun `AC-50 the settings log nothing so busy titles never reach a log`() {
        val settings = sources(inSettings = true)
        assertTrue(settings.any { it.name == "PlanSettingsFlow.kt" }, "no PlanSettingsFlow.kt in the settings package")

        val found = settings.filter { logCalls.containsMatchIn(it.readText()) }.map { it.name }

        assertEquals(emptyList(), found)
    }

    @Test
    fun `AC-50 the log check finds a log call`() {
        assertTrue(logCalls.containsMatchIn("println(block.title)"))
        assertTrue(logCalls.containsMatchIn("Log.d(TAG, title)"))
        assertTrue(!logCalls.containsMatchIn("val printed = blueprint(title)"))
    }
}
