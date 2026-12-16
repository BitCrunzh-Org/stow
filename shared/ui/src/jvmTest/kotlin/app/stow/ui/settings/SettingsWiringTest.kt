package app.stow.ui.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-27 the settings are part of the app (spec 003 AC-21, AC-35, AC-49): the shell's settings button in the
 * top corner opens `SettingsScreen` over the main screen, and its view settings run on one
 * `ViewSettingsFlow(engine.plan, engine::enqueue)`, so each change goes through the queue and the views show it
 * at once. A static check over `shared/ui`'s main sources outside the `settings` package, since the app's
 * wiring needs the real engine and cannot run here.
 */
class SettingsWiringTest {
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
            .filter { it.isFile && it.extension == "kt" && it.parentFile.name != "settings" }
            .joinToString("\n") { it.readText() }

    private fun assertFound(
        pattern: String,
        what: String,
    ) {
        assertTrue(Regex(pattern).containsMatchIn(appSources()), what)
    }

    @Test
    fun `AC-21 the settings button opens the settings`() {
        assertFalse(Regex("""onSettings\s*=\s*\{\s*}""").containsMatchIn(appSources()), "onSettings does nothing")
        assertFound("""\bSettingsScreen\s*\(""", "the app calls SettingsScreen")
    }

    @Test
    fun `AC-49 the view settings are changed through the sync queue over the shown plan`() {
        assertFound(
            """\bViewSettingsFlow\s*\(\s*engine\.plan\s*,\s*engine::enqueue\s*\)""",
            "the app makes ViewSettingsFlow(engine.plan, engine::enqueue)",
        )
    }

    @Test
    fun `AC-9 Sign out and the account in settings go through the session manager`() {
        assertFound(
            """\bAccountFlow\s*\([^)]*::account\b[^)]*::changeNickname\b[^)]*::signOut\b""",
            "the app makes AccountFlow(session::account, session::changeNickname, session::signOut)",
        )
    }
}
