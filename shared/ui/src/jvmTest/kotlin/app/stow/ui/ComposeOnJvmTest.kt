package app.stow.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test

/**
 * T-1 build set-up (AC-1): proves that Compose screen tests run headless on
 * the JVM test target of `:shared:ui` (ADR-0014 decision 1, plan 003 "Test
 * strategy"). Compose comes partly from Google's Maven repository, so this
 * test runs in CI, not in the agent sandbox (ADR-0014 "Consequences", OQ-13).
 */
@OptIn(ExperimentalTestApi::class)
class ComposeOnJvmTest {
    @Test
    fun `AC-1 Compose screen tests run on the JVM`() =
        runComposeUiTest {
            setContent { BasicText("Stow") }

            onNodeWithText("Stow").assertExists()
        }
}
