package app.stow.ui.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-12 the reminder settings are part of the app (spec 004 AC-3: kept on the server and following the user to a
 * new phone, like view settings): the settings screen's Reminders and Follow-up pages run on one
 * `ReminderSettingsFlow(engine.plan, engine::enqueue, …)` (the third argument, the platform's answer about exact
 * alarms for AC-10, is left to the implementer and T-13), so each change goes through the queue as
 * `UpdateReminderSettings` and the reminders are rescheduled from the shown plan (AC-9). A static check over
 * `shared/ui`'s main sources outside the `settings` package, since the app's wiring needs the real engine and
 * cannot run here (as [SettingsWiringTest]).
 */
class ReminderSettingsWiringTest {
    private fun appSources(): String {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.parentFile.name != "settings" }
            .joinToString("\n") { it.readText() }
    }

    @Test
    fun `AC-3 the reminder settings are changed through the sync queue over the shown plan`() {
        val wired = Regex("""\bReminderSettingsFlow\s*\(\s*engine\.plan\s*,\s*engine::enqueue\s*[,)]""")

        val what = "the app makes ReminderSettingsFlow(engine.plan, engine::enqueue)"
        assertTrue(wired.containsMatchIn(appSources()), what)
    }

    /**
     * T-13 (spec 004 AC-10): the Reminders page says so when the phone refused exact alarms, so the app hands
     * `ReminderSettingsFlow` the platform's answer as its third argument, from the `ExactAlarms` the platform
     * provides (`app.stow.client.reminders.ExactAlarms`; on Android the `AndroidReminderScheduler`). Where no
     * platform provides one (iOS, web), the answer is "allowed" and no note shows.
     */
    @Test
    fun `AC-10 the Reminders page is told whether the phone allows exact alarms`() {
        val sources = appSources()
        val withAnswer = Regex("""\bReminderSettingsFlow\s*\(\s*engine\.plan\s*,\s*engine::enqueue\s*,\s*[^\s)]""")

        assertTrue(withAnswer.containsMatchIn(sources), "ReminderSettingsFlow should get the exact-alarm answer")
        assertTrue(Regex("""\bExactAlarms\b""").containsMatchIn(sources), "the answer should come from ExactAlarms")
    }
}
