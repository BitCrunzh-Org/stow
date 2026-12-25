package app.stow.ui.task

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.ui.helper.says
import app.stow.ui.helper.words
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.task_sheet_anchor
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.resources.task_sheet_history
import app.stow.ui.resources.task_sheet_make_private
import app.stow.ui.resources.task_sheet_make_shared
import app.stow.ui.resources.task_sheet_unanchor
import app.stow.ui.task.SubtaskFixtures.LAUNDRY
import app.stow.ui.task.SubtaskFixtures.SORT
import app.stow.ui.task.SubtaskFixtures.rowOf
import app.stow.ui.theme.StowTheme
import org.jetbrains.compose.resources.StringResource
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Slice 003 T-40, first part (AC-37a, with AC-37 and AC-43): where the buttons of the task sheet are and how they look,
 * on a phone. The questions some of them ask are in [TaskSheetQuestionsScreenTest]; the same rules in the helper's app
 * are in `HelperTaskButtonsScreenTest`.
 *
 * API: [TaskSheetTags] gains `BUTTON_ICON`, the tag of the icon in each of the buttons, found in the unmerged tree. It
 * has no content description, as the word beside it says the same.
 *
 * Readings:
 * - "Every button" is each one with a word; the cross that closes the sheet is an icon alone as before.
 * - The buttons after Done may be beside each other or wrap. Delete is "apart" when there is more room above it than
 *   between any two rows of the others.
 * - "Filled" is most of the button in the theme's main colour, and "in the error colour" that something in it has that
 *   colour, whichever way it is drawn.
 * - The icons in one sheet are all different, since they are there to tell the buttons apart.
 */
@OptIn(ExperimentalTestApi::class)
class TaskSheetButtonsScreenTest {
    private val actions = RecordingTaskSheetActions()

    private val always =
        mapOf(
            TaskSheetTags.DONE to Res.string.next_done,
            TaskSheetTags.POSTPONE to Res.string.next_postpone,
            TaskSheetTags.EDIT to Res.string.task_sheet_edit,
            TaskSheetTags.HISTORY to Res.string.task_sheet_history,
            TaskSheetTags.DELETE to Res.string.task_sheet_delete,
        )
    private val plain =
        mapOf(
            TaskSheetTags.ANCHOR to Res.string.task_sheet_anchor,
            TaskSheetTags.MAKE_PRIVATE to Res.string.task_sheet_make_private,
        )
    private val anchoredAndPrivate =
        mapOf(
            TaskSheetTags.UNANCHOR to Res.string.task_sheet_unanchor,
            TaskSheetTags.MAKE_SHARED to Res.string.task_sheet_make_shared,
        )

    /** Runs [test] on the sheet of a plain task and on that of an Anchored and Private one, with their buttons. */
    private fun onEachSheet(test: ComposeUiTest.(Map<String, StringResource>) -> Unit) =
        listOf(false to always + plain, true to always + anchoredAndPrivate).forEach { (isSet, buttons) ->
            val steps = listOf(SubtaskTick(SORT.id, SORT.title, done = false))
            val sheet = TaskSheet(rowOf(LAUNDRY), anchored = isSet, private = isSet, subtasks = steps, addedBy = "Bo")
            runComposeUiTest {
                setContent {
                    StowTheme {
                        Box(Modifier.size(PHONE_WIDTH.dp, PHONE_HEIGHT.dp)) {
                            TaskSheetView(TaskSheetState(sheet), actions)
                        }
                    }
                }
                test(buttons)
            }
        }

    private fun inside(tag: String) = hasAnyAncestor(hasTestTag(tag))

    private fun iconIn(tag: String) = hasTestTag(TaskSheetTags.BUTTON_ICON) and inside(tag)

    /** Its place also when it is scrolled out of sight. */
    private fun SemanticsNode.place() =
        Rect(positionInRoot.x, positionInRoot.y, positionInRoot.x + size.width, positionInRoot.y + size.height)

    private fun ComposeUiTest.place(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().place()

    // ---- Where they are -----------------------------------------------------------

    @Test
    fun `AC-37a Done comes first and is as wide as what is in the sheet`() =
        onEachSheet { buttons ->
            val done = place(TaskSheetTags.DONE)
            (buttons - TaskSheetTags.DONE).keys.forEach {
                assertTrue(done.bottom <= place(it).top + ROUNDING, "$it at ${place(it)} is not below Done at $done")
            }
            val sheet = place(TaskSheetTags.SHEET)
            val margin = place(TaskSheetTags.TITLE).left - sheet.left
            assertEquals(margin, done.left - sheet.left, ROUNDING, "the left side of Done at $done in $sheet")
            assertEquals(margin, sheet.right - done.right, ROUNDING, "the right side of Done at $done in $sheet")
        }

    @Test
    fun `AC-37a Delete is last with more room above it than between the others`() =
        onEachSheet { buttons ->
            val others = (buttons - TaskSheetTags.DELETE).keys.map { place(it) }.sortedBy { it.top }
            val delete = place(TaskSheetTags.DELETE)
            val room = delete.top - others.maxOf { it.bottom }
            val between = others.zipWithNext { one, next -> next.top - one.bottom }.max()
            assertTrue(room > between + ROUNDING, "$room above Delete and $between between the others")
        }

    // ---- The icons ----------------------------------------------------------------

    @Test
    fun `AC-37a AC-43 every button has an icon beside its word and is called just the word`() =
        onEachSheet { buttons ->
            buttons.forEach { (tag, word) ->
                assertEquals(words(word), says(tag).trim(), "the name of $tag")
                val found = onAllNodes(iconIn(tag), useUnmergedTree = true).fetchSemanticsNodes()
                assertEquals(1, found.size, "the icons in $tag")
                assertEquals(null, found.single().config.getOrNull(SemanticsProperties.ContentDescription), tag)
                val icon = found.single().place()
                val text = onAllNodes(hasText(words(word)) and inside(tag), true).fetchSemanticsNodes().single().place()
                assertTrue(icon.width > 0 && icon.height > 0, "the icon in $tag is $icon")
                val isBeside = icon.right <= text.left + ROUNDING || text.right <= icon.left + ROUNDING
                val isOnItsLine = icon.center.y in text.top..text.bottom
                assertTrue(isBeside && isOnItsLine, "the icon in $tag is at $icon and the word at $text")
            }
        }

    /** Which pixels are drawn on, whatever the colours: those unlike the corner. */
    private fun ImageBitmap.shape(): List<Boolean> {
        val pixels = IntArray(width * height).also { readPixels(it) }
        return pixels.map { !Color(it).isLike(Color(pixels.first()), HALF) }
    }

    @Test
    fun `AC-37a the icons in the sheet are all different`() =
        onEachSheet { buttons ->
            val shapes =
                buttons.keys.associateWith { tag ->
                    onNodeWithTag(tag).performScrollTo()
                    onNode(iconIn(tag), useUnmergedTree = true).captureToImage().shape()
                }
            shapes.forEach { (tag, shape) -> assertTrue(true in shape, "the icon in $tag is empty") }
            val alike =
                shapes.keys
                    .groupBy { shapes.getValue(it) }
                    .values
                    .filter { it.size > 1 }
            assertEquals(emptyList(), alike, "the same icon")
        }

    // ---- How prominent they are ---------------------------------------------------

    private fun colours(): ColorScheme {
        lateinit var scheme: ColorScheme
        runComposeUiTest { setContent { StowTheme { scheme = MaterialTheme.colorScheme } } }
        return scheme
    }

    /** How much of the button tagged [tag] has the [colour], from 0 to 1. */
    private fun ComposeUiTest.shareOf(
        colour: Color,
        tag: String,
    ): Float {
        val image = onNodeWithTag(tag).performScrollTo().captureToImage()
        val pixels = IntArray(image.width * image.height).also { image.readPixels(it) }
        return pixels.count { Color(it).isLike(colour, SAME_COLOUR) }.toFloat() / pixels.size
    }

    private fun Color.isLike(
        other: Color,
        within: Float,
    ): Boolean {
        val differences = listOf(red - other.red, green - other.green, blue - other.blue)
        return differences.all { abs(it) < within }
    }

    @Test
    fun `AC-37a only Done is filled and only Delete is in the error colour`() {
        val scheme = colours()
        assertNotEquals(scheme.error, scheme.primary)
        onEachSheet { buttons ->
            val filled = buttons.keys.filter { shareOf(scheme.primary, it) > HALF }
            assertEquals(listOf(TaskSheetTags.DONE), filled)
            val inError = buttons.keys.filter { shareOf(scheme.error, it) > 0f }
            assertEquals(listOf(TaskSheetTags.DELETE), inError)
        }
    }

    private companion object {
        const val PHONE_WIDTH = 360
        const val PHONE_HEIGHT = 720

        /** Pixels a place may be off by rounding. */
        const val ROUNDING = 1f
        const val HALF = 0.5f
        const val SAME_COLOUR = 0.02f
    }
}
