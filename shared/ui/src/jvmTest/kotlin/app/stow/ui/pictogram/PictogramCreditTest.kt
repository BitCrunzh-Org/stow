package app.stow.ui.pictogram

import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_about
import app.stow.ui.resources.settings_pictogram_credit
import app.stow.ui.resources.task_form_pictogram
import app.stow.ui.resources.task_form_pictogram_clear
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-39 the credit the Mulberry licence asks for (spec 003 AC-52 "Settings has an Om Stow line that credits the
 * pictograms"; ADR-0016 "The repository has a NOTICE file with the same text") and the Danish words AC-52 names.
 * The NOTICE file is read from the repository root as [app.stow.ui.HardCodedTextTest] reads source files.
 *
 * Danish strings (from AC-52): `settings_about` ("Om Stow"), `settings_pictogram_credit` ("Piktogrammer:
 * Mulberry Symbols © Steve Lee, CC BY-SA 4.0"), `task_form_pictogram` ("Billede"), `task_form_pictogram_clear`
 * ("Fjern billede").
 */
class PictogramCreditTest {
    private val credit = "Piktogrammer: Mulberry Symbols © Steve Lee, CC BY-SA 4.0"

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    @Test
    fun `AC-52 the Om Stow line is called Om Stow`() {
        assertEquals("Om Stow", text(Res.string.settings_about))
    }

    @Test
    fun `AC-52 the credit line names Mulberry Symbols Steve Lee and the licence`() {
        assertEquals(credit, text(Res.string.settings_pictogram_credit))
    }

    @Test
    fun `AC-52 the picker row is called Billede and clearing is called Fjern billede`() {
        assertEquals("Billede", text(Res.string.task_form_pictogram))
        assertEquals("Fjern billede", text(Res.string.task_form_pictogram_clear))
    }

    @Test
    fun `AC-52 the repository has a NOTICE file with the pictogram credit`() {
        val notice = File(repoRoot(), "NOTICE")
        assertTrue(notice.isFile, "missing $notice")
        val content = notice.readText()

        assertTrue(credit in content, content)
        assertTrue("https://creativecommons.org/licenses/by-sa/4.0/" in content, content)
    }
}
