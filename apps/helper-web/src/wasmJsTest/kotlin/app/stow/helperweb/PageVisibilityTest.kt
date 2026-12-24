// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest; nor
// does it see that a parameter is used inside js("…").
@file:Suppress("FunctionNaming", "UnusedParameter")
@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-6 the page tells the plan's holder when it is seen (spec 005 AC-21), in a real browser.
 *
 * API (name chosen here): `internal fun watchVisibility(onShown: () -> Unit, onHidden: () -> Unit): () -> Unit`
 * calls the one that fits each time the page is shown or hidden. A page opened in the background is hidden at
 * once; one that is seen when it opens gives no call, as the holder asks then anyway. The answer stops watching.
 */
class PageVisibilityTest {
    private val seen = mutableListOf<String>()
    private var stop: () -> Unit = {}

    private fun watch() {
        stop = watchVisibility(onShown = { seen += "shown" }, onHidden = { seen += "hidden" })
    }

    @AfterTest
    fun putPageBack() {
        stop()
        forgetVisibility()
    }

    @Test
    fun `AC-21 the holder is told each time the page is hidden and shown`() {
        setVisibility("visible")
        watch()
        assertEquals(emptyList(), seen)

        setVisibility("hidden")
        setVisibility("visible")

        assertEquals(listOf("hidden", "shown"), seen)
    }

    @Test
    fun `AC-21 a page opened in the background is hidden from the start`() {
        setVisibility("hidden")
        watch()

        assertEquals(listOf("hidden"), seen)
    }

    @Test
    fun `AC-21 nothing is told after watching has stopped`() {
        setVisibility("visible")
        watch()
        stop()

        setVisibility("hidden")

        assertEquals(emptyList(), seen)
    }
}

/** Makes the page say it is [state] and tells its listeners, as the browser does. */
internal fun setVisibility(state: String): Unit =
    js(
        """{
        Object.defineProperty(document, 'visibilityState', { value: state, configurable: true });
        Object.defineProperty(document, 'hidden', { value: state === 'hidden', configurable: true });
        document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
    }""",
    )

internal fun forgetVisibility(): Unit = js("{ delete document.visibilityState; delete document.hidden; }")
