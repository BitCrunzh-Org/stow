@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import app.stow.client.helper.HelperApi
import app.stow.client.helper.HelperLink
import app.stow.client.helper.HelperSession
import app.stow.ui.OpenedLinks
import app.stow.ui.helper.HelperApp
import io.ktor.client.engine.js.Js
import kotlin.js.ExperimentalWasmJsInterop

/**
 * The helper web app's entry point, started by `start.js` in a browser that can run it. Compose for Web fetches
 * fallback fonts from another host by default; `fontFallbackUrl = null` turns that off, so the page loads nothing
 * from other hosts (spec 005 AC-2).
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val links = OpenedLinks(HelperLink::token)
    watchAddress(links)
    val session = HelperSession(HelperApi(pageOrigin(), Js.create()))
    ComposeViewport(
        viewportContainerId = "stow",
        configure = { fontFallbackUrl = null },
    ) {
        FocusVoice { HelperApp(session, links) }
    }
}

/** The server the page came from. */
private fun pageOrigin(): String = js("location.origin")
