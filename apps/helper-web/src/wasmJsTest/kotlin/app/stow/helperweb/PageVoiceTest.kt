// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest; nor
// does it see that a parameter is used inside js("…").
@file:Suppress("FunctionNaming", "LongParameterList", "MagicNumber", "TooManyFunctions", "UnusedParameter")
@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-1a reading Compose's hidden copy of the page and speaking through the page (spec 005 AC-44), in a real
 * browser. The page here is a stand-in, built as Compose 1.13 builds it: controls with a `role` under
 * `#cmp_a11y_root`, inside a shadow root. That the real page looks like this is a browser check.
 *
 * API (names chosen here), package `app.stow.helperweb`; the types are in [FocusVoiceTest]:
 * - `internal fun controlsOnPage(): List<PageControl>`: every element with a role under `#cmp_a11y_root`,
 *   wherever in the document's shadow roots that is, in page order; empty when there is no such copy.
 *   While a dialog (`aria-modal=true`) is open, the controls behind it are left out. The place is the
 *   element's `getBoundingClientRect`, the name its `aria-label`, else its text.
 * - `internal fun say(text: String)`: puts [text] in the app's own live region, before it returns. The region
 *   is an element with `aria-live` in the document itself (not in a shadow root), made on first use and kept.
 *
 * A name can hold a task title, so it stays in the page: nothing is written to the console. (That no main
 * source of this module logs at all is `PrivacyScanTest` in `shared/client`.)
 */
class PageVoiceTest {
    @BeforeTest
    fun startWithoutCopy() = removeCopy()

    @AfterTest
    fun takeCopyAway() = removeCopy()

    // ---- Reading the hidden copy ---------------------------------------------------------

    @Test
    fun `AC-44 the controls of the hidden copy are read with place role and name`() {
        addCopy(
            place(10, 20, 200, 40, "role='button' aria-label='Gem'", "") +
                place(10, 80, 300, 56, "role='checkbox'", "Vasketøj"),
        )

        val expected =
            listOf(
                PageControl(PageRect(10.0, 20.0, 200.0, 40.0), "button", "Gem"),
                PageControl(PageRect(10.0, 80.0, 300.0, 56.0), "checkbox", "Vasketøj"),
            )
        assertEquals(expected, controlsOnPage())
    }

    @Test
    fun `AC-44 a text field is named by its label and not by what is typed in it`() {
        addCopy(place(10, 20, 200, 40, "role='textbox' aria-label='Titel'", "Vask"))

        assertEquals(listOf("Titel"), controlsOnPage().map { it.name })
    }

    @Test
    fun `AC-44 parts of the copy without a role are left out`() {
        addCopy(
            place(0, 0, 400, 400, "", place(10, 20, 200, 40, "role='button'", "Gem")) +
                place(10, 80, 200, 20, "", "Kun tekst"),
        )

        assertEquals(listOf("Gem"), controlsOnPage().map { it.name })
    }

    @Test
    fun `AC-44 a page without the hidden copy has no controls`() {
        assertEquals(emptyList(), controlsOnPage())
    }

    @Test
    fun `AC-44 the controls behind an open dialog are left out`() {
        addCopy(
            place(10, 20, 200, 40, "role='button'", "Gem") +
                place(0, 0, 400, 400, "aria-modal='true'", place(10, 20, 200, 40, "role='button'", "Annuller")),
        )

        assertEquals(listOf("Annuller"), controlsOnPage().map { it.name })
    }

    @Test
    fun `AC-44 the focused control is found on the page and its name and role make the words`() {
        addCopy(
            place(10, 20, 200, 40, "role='button'", "Luk") + place(10, 80, 200, 40, "role='button'", "Gem"),
        )

        val said = spokenText(controlAt(PageRect(10.0, 80.0, 200.0, 40.0), controlsOnPage()), "knap").orEmpty()

        assertTrue(said.startsWith("Gem") && said.endsWith("knap"), "said: $said")
    }

    // ---- Speaking --------------------------------------------------------------------------

    @Test
    fun `AC-44 the words are put in a live region that screen readers read`() {
        say("Gem knap")

        assertEquals("Gem knap", liveText())
        assertTrue(liveRegionIsExposed(), "the live region is hidden from screen readers")
    }

    @Test
    fun `AC-44 new words replace the ones before`() {
        say("Luk knap")
        say("Gem knap")

        assertEquals("Gem knap", liveText())
    }

    @Test
    fun `AC-44 the same words twice in a row are said twice`() {
        // Two rows can both have a button "Udskyd"; a live region is only read when it changes.
        say("Udskyd knap")
        watchLiveRegion()

        say("Udskyd knap")

        assertTrue(liveRegionChanged(), "the live region did not change, so nothing would be read")
        assertEquals("Udskyd knap", liveText())
    }

    @Test
    fun `AC-44 a task title is shown as text and never run as markup`() {
        say("<b id='from-title'>Vask</b> knap")

        assertEquals("<b id='from-title'>Vask</b> knap", liveText())
    }

    @Test
    fun `AC-45 a task title that is read and said is not written to the console`() {
        addCopy(place(10, 20, 200, 40, "role='checkbox'", "Hemmelig opgave"))

        val written =
            consoleLinesDuring {
                val control = controlAt(PageRect(10.0, 20.0, 200.0, 40.0), controlsOnPage())
                spokenText(control, "afkrydsningsfelt")?.let(::say)
            }

        assertTrue("Hemmelig opgave" in liveText(), "the title was not said")
        assertEquals(0, written)
    }

    /** An element of the hidden copy at a fixed place, in CSS pixels. */
    private fun place(
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        attributes: String,
        content: String,
    ): String {
        val style = "position:fixed;left:${left}px;top:${top}px;width:${width}px;height:${height}px"
        return "<div $attributes style='$style'>$content</div>"
    }
}

private const val HOST = "test-compose-page"

private fun removeCopy() = removeElement(HOST)

private fun addCopy(content: String) = addShadowPage(HOST, "<div id='cmp_a11y_root'>$content</div>")

private fun removeElement(id: String): Unit = js("{ const e = document.getElementById(id); if (e) e.remove(); }")

private fun addShadowPage(
    id: String,
    html: String,
): Unit =
    js(
        """{
        const host = document.createElement('main');
        host.id = id;
        document.body.appendChild(host);
        host.attachShadow({ mode: 'open' }).innerHTML = html;
    }""",
    )

private fun liveText(): String = js("[...document.querySelectorAll('[aria-live]')].map(e => e.textContent).join('|')")

private fun liveRegionIsExposed(): Boolean =
    js(
        """{
        const e = document.querySelector('[aria-live]');
        const style = getComputedStyle(e);
        return e.isConnected && e.getAttribute('aria-live') !== 'off' && !e.closest('[aria-hidden=true], [inert]')
            && e.getClientRects().length > 0 && style.visibility === 'visible';
    }""",
    )

private fun watchLiveRegion(): Unit =
    js(
        """{
        globalThis.stowLiveWatch = new MutationObserver(() => {});
        const what = { childList: true, characterData: true, subtree: true };
        globalThis.stowLiveWatch.observe(document.querySelector('[aria-live]'), what);
    }""",
    )

private fun liveRegionChanged(): Boolean = js("globalThis.stowLiveWatch.takeRecords().length > 0")

/** How many console calls [block] makes. */
private fun consoleLinesDuring(block: () -> Unit): Int =
    js(
        """{
        const names = ['log', 'info', 'warn', 'error', 'debug', 'dir', 'table', 'trace'];
        const real = names.map(n => console[n]);
        let lines = 0;
        names.forEach(n => { console[n] = () => { lines++; }; });
        try { block(); } finally { names.forEach((n, i) => { console[n] = real[i]; }); }
        return lines;
    }""",
    )
