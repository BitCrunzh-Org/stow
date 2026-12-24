// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest; nor
// does it see that a parameter is used inside js("…").
@file:Suppress("FunctionNaming", "UnusedParameter")
@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import app.stow.client.helper.HelperLink
import app.stow.ui.OpenedLinks
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * T-5 the sign-in token in the page's address (spec 005 AC-4, AC-5), in a real browser.
 *
 * API (name chosen here): `internal fun watchAddress(links: OpenedLinks): () -> Unit` gives a sign-in link in the
 * address to [links] and takes the token out of the address and the history entry before it returns, and does the
 * same when the address changes later: a link opened in a tab that already shows the page only changes the part
 * after `#`, so the page is not loaded again. The answer stops watching.
 *
 * T-9 (AC-7) adds a last parameter `openInvitation: (String) -> Unit`, given the token of an invitation link in the
 * same way; `Main` passes `invitation::open`.
 */
class PageAddressTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE"
    private val links = OpenedLinks(HelperLink::token)
    private val invitations = mutableListOf<String>()
    private val before = pathAndHash()
    private var stop: () -> Unit = {}

    @AfterTest
    fun putAddressBack() {
        stop()
        setAddress(before)
    }

    @Test
    fun `AC-5 a link's token is taken out of the address and the history at once`() {
        setAddress("/helper/#token=$token")
        val entries = historyLength()

        stop = watchAddress(links) { invitations += it }

        assertEquals(token, links.token.value)
        assertEquals("/helper/", pathAndHash().removeSuffix("#"))
        assertEquals(entries, historyLength(), "a new entry leaves the old one with the token behind Back")
        assertFalse(token in historyState())
    }

    @Test
    fun `AC-5 a link opened in a tab that already shows the page is taken too`() {
        setAddress("/helper/")
        stop = watchAddress(links) { invitations += it }
        assertNull(links.token.value)

        setAddress("/helper/#token=$token")
        tellHashChanged()

        assertEquals(token, links.token.value)
        assertFalse(token in pathAndHash())
    }

    @Test
    fun `AC-5 the token is written to no storage or cookie`() {
        setAddress("/helper/#token=$token")

        stop = watchAddress(links) { invitations += it }

        assertFalse(token in allStored())
    }

    @Test
    fun `AC-7 an invitation's token is taken out of the address and kept nowhere else`() {
        setAddress("/helper/#invitation=$token")
        val entries = historyLength()
        stop = watchAddress(links) { invitations += it }
        assertEquals("/helper/", pathAndHash().removeSuffix("#"))

        setAddress("/helper/#invitation=second$token")
        tellHashChanged()

        assertEquals(listOf(token, "second$token"), invitations)
        assertNull(links.token.value, "an invitation is not a sign-in link")
        assertEquals(entries, historyLength())
        listOf(pathAndHash(), historyState(), allStored()).forEach { assertFalse(token in it, it) }
    }
}

private fun pathAndHash(): String = js("location.pathname + location.search + location.hash")

private fun setAddress(address: String): Unit = js("{ history.replaceState(null, '', address); }")

private fun historyLength(): Int = js("history.length")

private fun historyState(): String = js("String(JSON.stringify(history.state))")

private fun tellHashChanged(): Unit = js("{ window.dispatchEvent(new HashChangeEvent('hashchange')); }")

private fun allStored(): String = js("JSON.stringify([{ ...localStorage }, { ...sessionStorage }, document.cookie])")
