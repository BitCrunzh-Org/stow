package app.stow.helperweb

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import app.stow.ui.theme.StowTheme

/**
 * The helper web app's entry point. Compose for Web fetches fallback fonts from another host by default;
 * `fontFallbackUrl = null` turns that off, so the page loads nothing from other hosts (spec 005 AC-2).
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport(
        viewportContainerId = "stow",
        configure = { fontFallbackUrl = null },
    ) {
        StowTheme { FocusVoice { SpikeScreen() } }
    }
}
