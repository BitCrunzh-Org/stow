@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * Calls [onShown] and [onHidden] each time the page comes into view or leaves it, such as with a change of tab
 * (spec 005 AC-21). A page that opens in the background is hidden at once. Call the answer to stop watching.
 */
internal fun watchVisibility(
    onShown: () -> Unit,
    onHidden: () -> Unit,
): () -> Unit {
    if (isPageHidden()) onHidden()
    val listener = onVisibilityChange { if (isPageHidden()) onHidden() else onShown() }
    return { removeVisibilityListener(listener) }
}

private fun isPageHidden(): Boolean = js("document.visibilityState === 'hidden'")

@Suppress("UnusedParameter") // used in js("…")
private fun onVisibilityChange(then: () -> Unit): JsAny =
    js(
        """{
        const listener = () => then();
        document.addEventListener('visibilitychange', listener);
        return listener;
    }""",
    )

@Suppress("UnusedParameter") // used in js("…")
private fun removeVisibilityListener(listener: JsAny): Unit =
    js("document.removeEventListener('visibilitychange', listener)")
