package app.stow.ui.helper

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperArea
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.helper.HelperScreenFixtures.withSteps
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_detail_when
import app.stow.ui.resources.helper_move
import app.stow.ui.resources.helper_status_done
import app.stow.ui.resources.helper_status_planned
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.resources.today_skip_earlier
import app.stow.ui.resources.undo
import app.stow.ui.task.SubtaskTags
import app.stow.ui.theme.StowTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-30, first part (AC-48, with AC-22, AC-43 and AC-44): where the buttons of an opened task are and how they
 * look. The questions some of them ask are in [HelperTaskQuestionsScreenTest].
 *
 * API: [HelperTags] gains `BUTTON_ICON`, the tag of the icon in each of the buttons, found in the unmerged tree. It
 * has no content description, as the word beside it says the same.
 *
 * Readings:
 * - "Every button" is each one with a word: Done, Move, Skip, Edit, Delete and the Undo of a move. The cross that
 *   closes the task is an icon alone as before, and a subtask is ticked in a box and not with a button.
 * - The buttons after Done may be beside each other or wrap, so only their order in reading is looked at.
 * - "Filled" is most of the button in the theme's main colour, and "in the error colour" that something in it has
 *   that colour, whichever way it is drawn.
 */
@OptIn(ExperimentalTestApi::class)
class HelperTaskButtonsScreenTest {
    private val note = "Begynd med bordet"
    private val plan = HelperScreenFixtures.plan.withSteps(done = emptyList()).withNote(note)
    private val lessProminent = listOf(HelperTags.TASK_MOVE, HelperTags.TASK_SKIP, HelperTags.TASK_EDIT)
    private val buttons =
        mapOf(
            HelperTags.TASK_DONE to Res.string.helper_status_done,
            HelperTags.TASK_MOVE to Res.string.helper_move,
            HelperTags.TASK_SKIP to Res.string.today_skip_earlier,
            HelperTags.TASK_EDIT to Res.string.task_sheet_edit,
            HelperTags.undoMove(2) to Res.string.undo,
            HelperTags.TASK_DELETE to Res.string.task_sheet_delete,
        )

    private fun HelperPlan.withNote(note: String): HelperPlan {
        val changed = tasks.map { if (it.id == tidy.id) it.copy(note = note) else it }
        return copy(tasks = changed)
    }

    /** Tidy opened from Plan on a phone and on a wide page. */
    private fun onTidy(
        plan: HelperPlan = this.plan,
        test: ComposeUiTest.() -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest {
            val shown = HelperScreenFixtures.shown(plan)
            val state = shown.copy(connection = shown.connection.copy(permissions = plan.permissions))
            HelperPage(this, size, state).open(HelperArea.PLAN)
            choose(HelperTags.task(tidy.id, TODAY))
            test()
        }
    }

    private fun inside(tag: String) = hasAnyAncestor(hasTestTag(tag))

    /** Its place also when it is scrolled out of sight. */
    private fun SemanticsNode.place() =
        Rect(
            positionInRoot.x,
            positionInRoot.y,
            positionInRoot.x + size.width,
            positionInRoot.y + size.height,
        )

    private fun ComposeUiTest.place(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().place()

    /** The first place in the task that says just [words]. */
    private fun ComposeUiTest.placeOf(words: String): Rect {
        val said = onAllNodes(hasText(words) and inside(HelperTags.DETAILS), useUnmergedTree = true)
        return assertNotNull(said.fetchSemanticsNodes().firstOrNull(), "\"$words\" is not there").place()
    }

    private fun assertBelowEachOther(places: List<Pair<String, Rect>>) =
        places.zipWithNext().forEach { (one, next) ->
            assertTrue(one.second.bottom <= next.second.top + ROUNDING, "$next is not below $one")
        }

    /** Delete is below every text and control of the task but its own. */
    private fun ComposeUiTest.assertDeleteIsLast() {
        val isText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
        val isOther = !hasTestTag(HelperTags.TASK_DELETE) and !inside(HelperTags.TASK_DELETE)
        val others = onAllNodes((isText or hasClickAction()) and isOther and inside(HelperTags.DETAILS), true)
        val lowest = others.fetchSemanticsNodes().maxBy { it.place().bottom }
        val delete = place(HelperTags.TASK_DELETE)
        val isLast = lowest.place().bottom <= delete.top + ROUNDING
        assertTrue(isLast, "\"${lowest.says()}\" at ${lowest.place()} is not above Delete at $delete")
    }

    @Test
    fun `AC-48 Done is right under title and status then the other buttons the details and Delete last`() =
        onTidy {
            val top =
                listOf(
                    "title" to placeOf(tidy.title),
                    "status" to placeOf(words(Res.string.helper_status_planned)),
                    "Done" to place(HelperTags.TASK_DONE),
                )
            val rest =
                listOf(
                    "when" to placeOf(words(Res.string.helper_detail_when)),
                    "note" to placeOf(note),
                    "first subtask" to place(SubtaskTags.tick("s1")),
                    "history" to place(HelperTags.HISTORY),
                    "Delete" to place(HelperTags.TASK_DELETE),
                )
            val between = lessProminent.map { it to place(it) }
            between.forEach { assertBelowEachOther(top + it + rest) }

            val inReadingOrder = between.sortedWith(compareBy({ it.second.top }, { it.second.left }))
            assertEquals(lessProminent, inReadingOrder.map { it.first })
            assertDeleteIsLast()
        }

    @Test
    fun `AC-48 Done is as wide as what is in the task`() =
        onTidy {
            val sheet = place(HelperTags.DETAILS)
            val done = place(HelperTags.TASK_DONE)
            val margin = placeOf(tidy.title).left - sheet.left
            assertEquals(margin, done.left - sheet.left, ROUNDING, "the left side of Done at $done in $sheet")
            assertEquals(margin, sheet.right - done.right, ROUNDING, "the right side of Done at $done in $sheet")
        }

    @Test
    fun `AC-22 AC-48 Delete is last and alone also for a helper without the history or Done`() =
        listOf(PermissionPreset.FULL_SUPPORT, PermissionPreset.CO_PLANNER).forEach { preset ->
            onTidy(plan.copy(permissions = preset.permissions.sorted(), moves = null, waiting = null)) {
                assertFalse(isShown(HelperTags.HISTORY))
                assertEquals(preset == PermissionPreset.FULL_SUPPORT, isShown(HelperTags.TASK_DONE))
                val status = "status" to placeOf(words(Res.string.helper_status_planned))
                val details = "when" to placeOf(words(Res.string.helper_detail_when))
                lessProminent.filter { isShown(it) }.forEach { button ->
                    assertBelowEachOther(listOf(status, button to place(button), details))
                }
                assertDeleteIsLast()
            }
        }

    @Test
    fun `AC-48 on a phone Done is reached without scrolling also in a task with long details`() =
        runComposeUiTest {
            val long = plan.withNote("Begynd med bordet og tag så gulvet. ".repeat(40))
            HelperPage(this, HelperPage.PHONE, HelperScreenFixtures.shown(long)).open(HelperArea.PLAN)
            choose(HelperTags.task(tidy.id, TODAY))

            val page = place(HelperPage.PAGE)
            assertTrue(place(HelperTags.TASK_DELETE).top > page.bottom, "all fits, so the check proves nothing")
            val done = onNodeWithTag(HelperTags.TASK_DONE).fetchSemanticsNode()
            assertEquals(done.place(), done.boundsInRoot, "a part of Done is scrolled out of sight")
            assertTrue(done.place().bottom <= page.bottom, "Done at ${done.place()} is below the page at $page")
            onNodeWithTag(HelperTags.TASK_DONE).performClick()
            waitForIdle()
            assertTrue(isShown(HelperTags.MARK_NOTE))
        }

    @Test
    fun `AC-43 AC-44 AC-48 every button has an icon beside its word and is called just the word`() =
        onTidy {
            buttons.forEach { (tag, word) ->
                assertEquals(words(word), says(tag).trim(), "the name of $tag")
                val icons = onAllNodes(hasTestTag(HelperTags.BUTTON_ICON) and inside(tag), useUnmergedTree = true)
                val found = icons.fetchSemanticsNodes()
                assertEquals(1, found.size, "the icons in $tag")
                val icon = found.single().place()
                val text = onAllNodes(hasText(words(word)) and inside(tag), true).fetchSemanticsNodes().single().place()
                assertTrue(icon.width > 0 && icon.height > 0, "the icon in $tag is $icon")
                val isBeside = icon.right <= text.left + ROUNDING || text.right <= icon.left + ROUNDING
                val isOnItsLine = icon.center.y in text.top..text.bottom
                assertTrue(isBeside && isOnItsLine, "the icon in $tag is at $icon and the word at $text")
            }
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
        return pixels.count { Color(it).isLike(colour) }.toFloat() / pixels.size
    }

    private fun Color.isLike(other: Color): Boolean {
        val differences = listOf(red - other.red, green - other.green, blue - other.blue)
        return differences.all { abs(it) < SAME_COLOUR }
    }

    @Test
    fun `AC-48 only Done is filled and only Delete is in the error colour`() {
        val scheme = colours()
        assertNotEquals(scheme.error, scheme.primary)
        onTidy {
            val filled = buttons.keys.filter { shareOf(scheme.primary, it) > HALF }
            assertEquals(listOf(HelperTags.TASK_DONE), filled)
            val inError = buttons.keys.filter { shareOf(scheme.error, it) > 0f }
            assertEquals(listOf(HelperTags.TASK_DELETE), inError)
        }
    }

    private companion object {
        /** Pixels a place may be off by rounding. */
        const val ROUNDING = 1f
        const val HALF = 0.5f
        const val SAME_COLOUR = 0.02f
    }
}
