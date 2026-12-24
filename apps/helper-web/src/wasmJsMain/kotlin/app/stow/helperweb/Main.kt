@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import app.stow.client.helper.HelperActionSender
import app.stow.client.helper.HelperApi
import app.stow.client.helper.HelperConnection
import app.stow.client.helper.HelperInvitation
import app.stow.client.helper.HelperLink
import app.stow.client.helper.HelperPlanHolder
import app.stow.client.helper.HelperSession
import app.stow.ui.OpenedLinks
import app.stow.ui.helper.HelperApp
import io.ktor.client.engine.js.Js
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.time.Clock

/**
 * The helper web app's entry point, started by `start.js` in a browser that can run it. Compose for Web fetches
 * fallback fonts from another host by default; `fontFallbackUrl = null` turns that off, so the page loads nothing
 * from other hosts (spec 005 AC-2); [EmojiFonts] has the emoji. [PageResources] keeps the pictures shown out of
 * the browser's storage (AC-5).
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalResourceApi::class)
fun main() {
    val links = OpenedLinks(HelperLink::token)
    val api = HelperApi(pageOrigin(), Js.create())
    val session = HelperSession(api)
    val notifications = PageNotifications()
    val plan = HelperPlanHolder(api, session, Clock.System, notifications.permission)
    val invitation = HelperInvitation(api, session, plan)
    val connection = HelperConnection(api, session, plan)
    val sender = HelperActionSender(api, session, plan)
    watchAddress(links, invitation::open)
    watchVisibility(plan::onShown, plan::onHidden)
    ComposeViewport(
        viewportContainerId = "stow",
        configure = { fontFallbackUrl = null },
    ) {
        CompositionLocalProvider(LocalResourceReader provides PageResources) {
            EmojiFonts()
            FocusVoice {
                HelperApp(session, links, plan, invitation, connection, sender, notifications, Clock.System)
            }
        }
    }
}

/** The server the page came from. */
private fun pageOrigin(): String = js("location.origin")
