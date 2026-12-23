package app.stow.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Spec 004 T-13 (AC-15) the tap routing is part of the app: `App.kt` offers `handleOpenRequest` to the app
 * shells (next to `handleOpenedUrl`), the app modules hold one `OpenRequests`, and the main screen hands it to
 * `StowShell` with the task sheet's `openOccurrence` as `onOpenTask`. A static check over `shared/ui`'s main
 * sources, since the main screen needs the real engine and cannot run here.
 */
class OpenRequestsWiringTest {
    private fun uiMain(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui")
    }

    private fun source(path: String): String = File(uiMain(), path).readText()

    @Test
    fun `AC-15 the app shells can hand a tapped reminder to the shared app`() {
        val app = source("App.kt")

        assertTrue(Regex("""\bfun\s+handleOpenRequest\s*\(""").containsMatchIn(app), "App.kt has handleOpenRequest")
        assertTrue(Regex("""\bOpenRequests\b""").containsMatchIn(app), "handleOpenRequest goes to OpenRequests")
    }

    @Test
    fun `AC-15 the app modules hold one OpenRequests`() {
        val modules = source("di/StowModules.kt")

        assertTrue(Regex("""single\s*\{\s*OpenRequests\s*\(""").containsMatchIn(modules), "one OpenRequests per app")
    }

    @Test
    fun `AC-15 the main screen hands the taps to the shell and opens the task sheet by occurrence`() {
        val app = source("App.kt")

        assertTrue(Regex("""\brequests\s*=""").containsMatchIn(app), "MainScreen passes requests to StowShell")
        assertTrue(Regex("""\bonOpenTask\s*=""").containsMatchIn(app), "MainScreen passes onOpenTask to StowShell")
        assertTrue(Regex("""\bopenOccurrence\b""").containsMatchIn(app), "onOpenTask opens the task sheet")
    }
}
