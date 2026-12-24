// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest.
@file:Suppress("FunctionNaming", "MagicNumber", "TooManyFunctions")

package app.stow.helperweb

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-1a what a screen reader is told when Tab moves the focus (spec 005 AC-44; `spike.md` finding 1). Compose
 * keeps a hidden copy of the page for screen readers but does not mark the focused control in it, so the app
 * finds the copy's control at the focused place and says its name and role.
 *
 * API (names chosen here), package `app.stow.helperweb`:
 * - `internal data class PageRect(val left: Double, val top: Double, val width: Double, val height: Double)`:
 *   a place on the page in CSS pixels.
 * - `internal data class PageControl(val rect: PageRect, val role: String, val name: String)`: a control of
 *   the hidden copy; `role` is its ARIA role ("button").
 * - `internal fun controlAt(focused: PageRect, controls: List<PageControl>): PageControl?`: the control at the
 *   focused place, give or take rounding (under a pixel on each side); null when none is there.
 * - `internal fun focusedControl(focused: PageRect, controls: List<PageControl>): PageControl?`: as
 *   `controlAt`, but where no control is just there, the text field around the place: in a text field Compose
 *   gives the place of the line being typed in, not of the field.
 * - `internal fun roleWord(role: String): StringResource?`: the role's Danish word, from the module's Compose
 *   resources; null for a role without one.
 * - `internal fun spokenText(control: PageControl?, roleWord: String?): String?`: the name, then the role's
 *   word; null when there is nothing to say.
 *
 * Reading the hidden copy and the speaking itself are in [PageVoiceTest].
 */
class FocusVoiceTest {
    private val save = PageControl(PageRect(16.0, 700.0, 688.0, 40.0), "button", "Gem")
    private val close = PageControl(PageRect(656.0, 16.0, 48.0, 48.0), "button", "Luk")
    private val title = PageControl(PageRect(16.0, 72.0, 688.0, 64.0), "textbox", "Titel")
    private val controls = listOf(close, title, save)

    // ---- Which control has the focus ----------------------------------------------

    @Test
    fun `AC-44 the control at the focused place is found`() {
        controls.forEach { assertEquals(it, controlAt(it.rect, controls)) }
    }

    @Test
    fun `AC-44 rounding of the place does not hide the control`() {
        val focused = PageRect(16.3, 699.6, 687.7, 40.4)

        assertEquals(save, controlAt(focused, controls))
    }

    @Test
    fun `AC-44 no control is found at an unknown place`() {
        assertNull(controlAt(PageRect(300.0, 300.0, 100.0, 40.0), controls))
    }

    @Test
    fun `AC-44 a control beside the focused place is not taken for it`() {
        val nextToSave = PageRect(16.0, 652.0, 688.0, 40.0)

        assertNull(controlAt(nextToSave, controls))
    }

    @Test
    fun `AC-44 a control inside a larger one is told apart from it`() {
        val row = PageControl(PageRect(16.0, 200.0, 688.0, 56.0), "button", "Vasketøj")
        val tick = PageControl(PageRect(16.0, 204.0, 48.0, 48.0), "checkbox", "Færdig")

        assertEquals(tick, controlAt(tick.rect, listOf(row, tick)))
        assertEquals(row, controlAt(row.rect, listOf(row, tick)))
    }

    @Test
    fun `AC-44 of two controls at one place the later one is found as it lies on top`() {
        val behind = PageControl(save.rect, "button", "Kalender")

        assertEquals(save, controlAt(save.rect, listOf(behind, save)))
    }

    @Test
    fun `AC-44 nothing is found on a page without controls`() {
        assertNull(controlAt(save.rect, emptyList()))
    }

    @Test
    fun `AC-44 a focused line inside a text field gives the text field`() {
        val line = PageRect(32.0, 92.0, 656.0, 24.0)

        assertEquals(title, focusedControl(line, controls))
    }

    @Test
    fun `AC-44 a focused place inside something other than a text field gives nothing`() {
        val insideSave = PageRect(32.0, 708.0, 656.0, 24.0)

        assertNull(focusedControl(insideSave, controls))
    }

    @Test
    fun `AC-44 a control just at the focused place wins over a text field around it`() {
        val clear = PageControl(PageRect(648.0, 80.0, 48.0, 48.0), "button", "Ryd")

        assertEquals(clear, focusedControl(clear.rect, listOf(clear, title)))
        assertEquals(clear, focusedControl(clear.rect, listOf(title, clear)))
    }

    // ---- What is said ---------------------------------------------------------------

    @Test
    fun `AC-44 the name is said first and then the role`() {
        val said = assertNotNull(spokenText(save, "knap"))

        assertTrue(said.startsWith("Gem"), said)
        assertTrue(said.endsWith("knap"), said)
    }

    @Test
    fun `AC-44 a control whose role has no word is said by its name`() {
        assertEquals("Gem", spokenText(save, null))
    }

    @Test
    fun `AC-44 nothing is said when no control was found`() {
        assertNull(spokenText(null, null))
        assertNull(spokenText(null, "knap"))
    }

    @Test
    fun `AC-44 nothing is said for a control without a name`() {
        assertNull(spokenText(save.copy(name = ""), "knap"))
        assertNull(spokenText(save.copy(name = " \n"), "knap"))
    }

    // ---- The roles --------------------------------------------------------------------

    @Test
    fun `AC-44 every role the screens use has its own word`() {
        val roles = listOf("button", "checkbox", "switch", "radio", "tab", "textbox")

        val words = roles.map { assertNotNull(roleWord(it), "no word for $it").key }

        assertEquals(roles.size, words.toSet().size, "words shared between roles: $words")
    }

    /** Compose for Web gives a button that is also a heading, as "Færdige (1)", the heading's role. */
    @Test
    fun `AC-44 a heading that Tab moves to is called a button`() {
        assertEquals("role_button", roleWord("heading")?.key)
    }

    @Test
    fun `AC-44 an unknown role has no word`() {
        assertNull(roleWord("generic"))
        assertNull(roleWord(""))
    }
}
