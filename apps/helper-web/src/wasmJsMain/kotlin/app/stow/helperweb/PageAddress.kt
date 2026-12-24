@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import app.stow.client.helper.HelperLink
import app.stow.ui.OpenedLinks
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * Gives a sign-in link in the page's address to [links], and the token of an invitation link to [openInvitation]
 * (AC-7), now and when the address changes later: a link opened in a tab that already shows the page only changes
 * the part after `#`. The token is taken out of the address and its history entry at once (spec 005 AC-5). Call the
 * answer to stop watching.
 */
internal fun watchAddress(
    links: OpenedLinks,
    openInvitation: (String) -> Unit,
): () -> Unit {
    val take = {
        val address = pageAddress()
        val invitation = HelperLink.invitation(address)
        invitation?.let(openInvitation)
        if (invitation != null || links.open(address)) dropAddressEnd()
    }
    take()
    val listener = onHashChange(take)
    return { removeHashListener(listener) }
}

private fun pageAddress(): String = js("location.href")

/** Replaces the history entry; a new one would leave the token behind Back. */
private fun dropAddressEnd(): Unit = js("history.replaceState(null, '', location.pathname + location.search)")

@Suppress("UnusedParameter") // used in js("…")
private fun onHashChange(then: () -> Unit): JsAny =
    js(
        """{
        const listener = () => then();
        window.addEventListener('hashchange', listener);
        return listener;
    }""",
    )

@Suppress("UnusedParameter") // used in js("…")
private fun removeHashListener(listener: JsAny): Unit = js("window.removeEventListener('hashchange', listener)")
