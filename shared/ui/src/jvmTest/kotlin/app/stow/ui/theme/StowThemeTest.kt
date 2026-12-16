package app.stow.ui.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.isUnspecified
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-16 theme (AC-43): the type scale is in `sp`, so text follows the phone's
 * font size setting.
 *
 * API (plan 003 `shared/ui` `theme`; name chosen by these tests):
 * `@Composable fun StowTheme(content: @Composable () -> Unit)`, a Material 3
 * theme whose `MaterialTheme.typography` is Stow's type scale.
 */
@OptIn(ExperimentalTestApi::class)
class StowThemeTest {
    private fun Typography.styles(): Map<String, TextStyle> =
        mapOf(
            "displayLarge" to displayLarge,
            "displayMedium" to displayMedium,
            "displaySmall" to displaySmall,
            "headlineLarge" to headlineLarge,
            "headlineMedium" to headlineMedium,
            "headlineSmall" to headlineSmall,
            "titleLarge" to titleLarge,
            "titleMedium" to titleMedium,
            "titleSmall" to titleSmall,
            "bodyLarge" to bodyLarge,
            "bodyMedium" to bodyMedium,
            "bodySmall" to bodySmall,
            "labelLarge" to labelLarge,
            "labelMedium" to labelMedium,
            "labelSmall" to labelSmall,
        )

    @Test
    fun `AC-43 every text size in the theme is in sp`() =
        runComposeUiTest {
            var typography: Typography? = null
            setContent { StowTheme { typography = MaterialTheme.typography } }
            waitForIdle()

            val styles = checkNotNull(typography).styles()
            styles.forEach { (name, style) ->
                assertTrue(style.fontSize.isSp, "$name font size ${style.fontSize} is not in sp")
                assertTrue(
                    style.lineHeight.isSp || style.lineHeight.isEm || style.lineHeight.isUnspecified,
                    "$name line height ${style.lineHeight} does not follow the font size",
                )
            }
        }

    @Test
    fun `AC-43 text in the theme grows with the phone font size setting`() =
        runComposeUiTest {
            setContent {
                StowTheme {
                    Column {
                        CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                            Text("Vaske op", Modifier.testTag("normal"), style = MaterialTheme.typography.bodyLarge)
                        }
                        CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                            Text("Vaske op", Modifier.testTag("large"), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            val normal = onNodeWithTag("normal").fetchSemanticsNode().size.height
            val large = onNodeWithTag("large").fetchSemanticsNode().size.height
            assertTrue(large > normal, "text at font scale 2 ($large px) is not taller than at 1 ($normal px)")
        }
}
