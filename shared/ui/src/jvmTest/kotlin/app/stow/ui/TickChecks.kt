package app.stow.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_unmark_name
import app.stow.ui.resources.today_mark_done
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** What the tests of the ticks on the task cards share (slice 003 AC-39a, slice 005 AC-49). */
@OptIn(ExperimentalTestApi::class)
internal object TickChecks {
    /** The tick [tag] of [title] is a checkbox that says whether it is checked, and is named by what a press does. */
    fun ComposeUiTest.assertTick(
        tag: String,
        title: String,
        isChecked: Boolean,
    ) {
        val config = onNodeWithTag(tag).fetchSemanticsNode().config
        val state = if (isChecked) ToggleableState.On else ToggleableState.Off
        assertEquals(state, config.getOrNull(SemanticsProperties.ToggleableState), tag)
        assertEquals(Role.Checkbox, config.getOrNull(SemanticsProperties.Role), tag)
        assertEquals(nameOf(title, isChecked), onNodeWithTag(tag).screenReaderLabel())
    }

    fun nameOf(
        title: String,
        isChecked: Boolean,
    ): String {
        val name = if (isChecked) Res.string.task_unmark_name else Res.string.today_mark_done
        return runBlocking { getString(name, title) }
    }

    /** The ticks [checked] and [unchecked] do not look the same, whatever colours they have. */
    fun ComposeUiTest.assertLookDifferent(
        checked: String,
        unchecked: String,
    ) = assertFalse(shape(checked) == shape(unchecked), "$checked looks as $unchecked")

    /** Which pixels are part of the picture, and not of the card behind it. */
    private fun ComposeUiTest.shape(tag: String): List<Boolean> {
        val image = onNodeWithTag(tag).captureToImage()
        val pixels = IntArray(image.width * image.height)
        image.readPixels(pixels)
        return pixels.map { it != pixels[0] }
    }

    fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), true).fetchSemanticsNodes().isNotEmpty()

    /** Presses each of [tags] that is there, whether it is turned off or not. */
    fun ComposeUiTest.pressAll(tags: List<String>) =
        tags.filter { has(it) }.forEach {
            onNodeWithTag(it).performClick()
            waitForIdle()
        }
}
