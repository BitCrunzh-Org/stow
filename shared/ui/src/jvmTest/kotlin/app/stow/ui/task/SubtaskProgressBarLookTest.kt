package app.stow.ui.task

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.stow.client.views.SubtaskProgress
import app.stow.ui.theme.StowTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * Spec 006 AC-12: the subtask progress bar is a plain thin bar, filled by the share of ticked subtasks. It has
 * no stop-indicator dot at its right end (Material 3's `LinearProgressIndicator` draws one by default in the
 * indicator colour). Checked by pixels: the bar is drawn 300 dp wide at density 2 in the Stow theme at 1 of 3
 * ticked, and along its middle row the right end must look like the empty track (sampled at 70 % of the
 * width), not like the filled part (sampled at 10 %). Colours are read from the drawn bar itself, so the test
 * does not pin which colours the bar uses.
 */
@OptIn(ExperimentalTestApi::class)
class SubtaskProgressBarLookTest {
    private fun drawnBar(progress: SubtaskProgress): PixelMap {
        var pixels: PixelMap? = null
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    StowTheme {
                        Box(Modifier.width(300.dp)) {
                            SubtaskProgressBar("occ-laundry", progress)
                        }
                    }
                }
            }
            pixels = onNodeWithTag(SubtaskTags.progress("occ-laundry")).captureToImage().toPixelMap()
        }
        return checkNotNull(pixels)
    }

    @Test
    fun `AC-12 the subtask progress bar has no stop dot at its right end`() {
        val bar = drawnBar(SubtaskProgress(done = 1, total = 3))
        val middle = bar.height / 2
        val filled = bar[bar.width / 10, middle]
        val track = bar[bar.width * 7 / 10, middle]
        assertNotEquals(filled, track, "the filled part and the track look the same")

        val rightEnd: List<Color> = (bar.width - 10 until bar.width - 3).map { bar[it, middle] }

        assertEquals(List(rightEnd.size) { track }, rightEnd, "the right end must be plain track, with no dot")
    }
}
