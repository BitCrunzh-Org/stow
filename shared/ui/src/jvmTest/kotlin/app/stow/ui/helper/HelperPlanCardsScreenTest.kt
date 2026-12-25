package app.stow.ui.helper

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.CardChecks.LARGEST_FONT_SCALE
import app.stow.ui.CardChecks.PAGE_HEIGHT
import app.stow.ui.CardChecks.PHONE_WIDTH
import app.stow.ui.CardChecks.assertEasyToHit
import app.stow.ui.CardChecks.assertOnCards
import app.stow.ui.CardChecks.node
import app.stow.ui.helper.HelperScreenFixtures.THURSDAY
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.call
import app.stow.ui.helper.HelperScreenFixtures.evening
import app.stow.ui.helper.HelperScreenFixtures.laundry
import app.stow.ui.helper.HelperScreenFixtures.medicine
import app.stow.ui.helper.HelperScreenFixtures.shopping
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.helper.HelperScreenFixtures.walk
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_will_be_done
import app.stow.ui.resources.task_move_name
import app.stow.ui.resources.today_mark_done
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-32 (AC-49, with AC-22, AC-32, AC-34, AC-44 and AC-48): each task of the day in Plan on a card of its own
 * with a round tick and a Move button. That they are turned off on the user's phone is in
 * [app.stow.ui.helpers.SeenByHelperScreenTest], and that they are read, reached and named as every other control in
 * [HelperControlsTest] and [HelperFontScaleTest].
 *
 * API: [HelperTags] gains `rowDone(taskId, repeatDate)` and `rowMove(taskId, repeatDate)`. `task(taskId, repeatDate)`
 * stays on what opens the task. The two are icons alone, with the phone's names: `today_mark_done` and
 * `task_move_name` ("Flyt %1$s").
 *
 * Readings:
 * - A missed task can be marked and moved, as when it is opened. One that is skipped has neither, and one that is done
 *   only the tick, which takes the mark back (slice 003 T-43; [HelperPlanUntickScreenTest]).
 * - An Anchored task has no Move, also if a helper should be allowed to move one some day.
 * - The tasks are the only ones on cards: a busy time stays as it is.
 * - After a move from the card, as after one that is cancelled, no opened task lies over the plan.
 */
@OptIn(ExperimentalTestApi::class)
class HelperPlanCardsScreenTest {
    private val plan = HelperScreenFixtures.plan
    private val tasks = listOf(medicine, shopping, evening, tidy, laundry, walk, call)

    private fun with(
        permissions: Set<Permission>,
        plan: HelperPlan = this.plan,
    ): HelperPlanState.Shown {
        val sorted = permissions.sorted()
        val state = HelperScreenFixtures.shown(plan.copy(permissions = sorted))
        return state.copy(connection = state.connection.copy(permissions = sorted))
    }

    private fun onPlan(test: ComposeUiTest.(HelperPage) -> Unit) =
        listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
            runComposeUiTest { test(HelperPage(this, size).open(HelperArea.PLAN)) }
        }

    /** The whole of Plan on a phone without scrolling. */
    private fun onHighPhone(
        fontScale: Float = 1f,
        test: ComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(Size(PHONE_WIDTH, PAGE_HEIGHT), Density(1f, fontScale)) {
        HelperPage(this, DpSize(PHONE_WIDTH.dp, PAGE_HEIGHT.dp)).open(HelperArea.PLAN)
        test()
    }

    private fun card(task: HelperTaskDto) = HelperTags.task(task.id, TODAY)

    private fun tick(task: HelperTaskDto) = HelperTags.rowDone(task.id, TODAY)

    private fun move(task: HelperTaskDto) = HelperTags.rowMove(task.id, TODAY)

    private fun ComposeUiTest.pass(seconds: Int) {
        mainClock.advanceTimeBy(seconds * 1_000L)
        waitForIdle()
    }

    private fun ComposeUiTest.press(key: Key) {
        onAllNodes(isFocused())[0].performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.focusedTag() =
        onAllNodes(isFocused())
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.TestTag)

    @Test
    fun `AC-49 each task of the day is on a card of its own`() =
        onHighPhone {
            // Those with a time have the busy time between them.
            val fromTheTop = tasks.sortedBy { node(card(it)).positionInRoot.y }.map { card(it) }
            assertOnCards(fromTheTop) {
                val panel = node(HelperTags.DAY).boundsInRoot
                Offset(panel.left + 4f, panel.center.y)
            }
        }

    @Test
    fun `AC-22 AC-49 a card has the tick and Move only when the helper may and it fits the task`() =
        runComposeUiTest {
            val page = HelperPage(this).open(HelperArea.PLAN)

            fun shownFor(permissions: Set<Permission>): Pair<List<HelperTaskDto>, List<HelperTaskDto>> {
                page.state = with(permissions)
                waitForIdle()
                return tasks.filter { isShown(tick(it)) } to tasks.filter { isShown(move(it)) }
            }
            val movable = listOf(shopping, evening, tidy, call)
            val withTick = listOf(medicine, shopping, evening, tidy, laundry, call)
            assertEquals(withTick to movable, shownFor(PermissionPreset.FULL_SUPPORT.permissions))
            assertEquals(emptyList<HelperTaskDto>() to movable, shownFor(PermissionPreset.CO_PLANNER.permissions))
            val neither = emptyList<HelperTaskDto>() to emptyList<HelperTaskDto>()
            assertEquals(neither, shownFor(PermissionPreset.SEE_ONLY.permissions))
        }

    @Test
    fun `AC-32 AC-49 Move leaves the card when the user anchors the task`() =
        onPlan { page ->
            assertTrue(isShown(move(tidy)))
            val anchored = plan.tasks.map { if (it.id == tidy.id) it.copy(anchored = true) else it }
            page.state = HelperScreenFixtures.shown(plan.copy(tasks = anchored))
            waitForIdle()
            assertFalse(isShown(move(tidy)))
            assertTrue(isShown(tick(tidy)))
        }

    @Test
    fun `AC-44 AC-49 the tick and Move are icons that name the task`() =
        onPlan {
            assertEquals(words(Res.string.today_mark_done, tidy.title), says(tick(tidy)).trim())
            assertEquals("Flyt ${tidy.title}", words(Res.string.task_move_name, tidy.title))
            assertEquals(words(Res.string.task_move_name, tidy.title), says(move(tidy)).trim())
        }

    @Test
    fun `AC-44 AC-49 the tick and Move are 48 dp and stand apart also at the largest font size`() =
        listOf(1f, LARGEST_FONT_SCALE).forEach { scale ->
            onHighPhone(scale) { listOf(shopping, evening, tidy, call).forEach { assertEasyToHit(tick(it), move(it)) } }
        }

    // ---- Done ----------------------------------------------------------------------

    @Test
    fun `AC-34 AC-49 the tick can be undone for 5 seconds and is then sent once without opening the task`() =
        onPlan { page ->
            choose(tick(tidy))
            assertFalse(isShown(HelperTags.DETAILS))
            assertTrue(words(Res.string.helper_will_be_done, tidy.title) in says(HelperTags.MARK_NOTE))
            choose(HelperTags.MARK_UNDO)
            pass(seconds = 6)
            assertEquals(emptyList(), page.sent)

            choose(tick(tidy))
            pass(seconds = 4)
            assertEquals(emptyList(), page.sent)
            pass(seconds = 2)
            assertEquals(listOf(listOf<Action>(Action.MarkDone("", tidy.id, TODAY))), page.sent)
            assertFalse(isShown(HelperTags.MARK_NOTE))
        }

    @Test
    fun `AC-34 AC-49 a tick on a second card does not lose the first`() =
        onPlan { page ->
            choose(tick(tidy))
            choose(tick(medicine))
            pass(seconds = 6)
            val done = listOf(tidy, medicine).map { Action.MarkDone("", it.id, TODAY) }
            assertEquals<List<Action>>(done, page.sent.flatten())
        }

    // ---- Move ----------------------------------------------------------------------

    @Test
    fun `AC-49 Move opens its page without opening the task and sends nothing before a day is confirmed`() =
        onPlan { page ->
            choose(move(tidy))
            assertTrue(isShown(HelperTags.MOVE_DIALOG))
            assertTrue(tidy.title in says(HelperTags.MOVE_DIALOG))
            assertFalse(isShown(HelperTags.DETAILS))
            choose(HelperTags.moveDay(THURSDAY))
            assertEquals(emptyList(), page.sent)

            choose(HelperTags.MOVE_CONFIRM)
            assertEquals(listOf(listOf<Action>(Action.MoveByHand("", tidy.id, TODAY, THURSDAY, null))), page.sent)
            assertFalse(isShown(HelperTags.MOVE_DIALOG))
            assertFalse(isShown(HelperTags.DETAILS), "it was not open before")
            assertTrue(isShown(card(shopping)))
        }

    @Test
    fun `AC-44 AC-49 leaving the Move page goes back to the plan with the focus on the button it came from`() {
        val ways =
            listOf<ComposeUiTest.() -> Unit>(
                { choose(HelperTags.MOVE_CANCEL) },
                { onNodeWithTag(HelperTags.MOVE_DIALOG).performKeyInput { pressKey(Key.Escape) } },
            )
        ways.forEach { leave ->
            onPlan { page ->
                // Two in turn, so that it is not always the same one.
                listOf(shopping, tidy).forEach { task ->
                    choose(move(task))
                    leave()
                    waitForIdle()
                    assertFalse(isShown(HelperTags.MOVE_DIALOG))
                    assertFalse(isShown(HelperTags.DETAILS))
                    assertEquals(move(task), focusedTag())
                }
                assertEquals(emptyList(), page.sent)
            }
        }
    }

    @Test
    fun `AC-44 AC-48 AC-49 after Move on a card the opened task still gets its own focus back`() =
        onPlan {
            choose(move(tidy))
            choose(HelperTags.MOVE_CANCEL)
            choose(card(tidy))
            choose(HelperTags.TASK_MOVE)
            choose(HelperTags.MOVE_CANCEL)
            assertTrue(isShown(HelperTags.DETAILS))
            assertEquals(HelperTags.TASK_MOVE, focusedTag())

            choose(HelperTags.DETAILS_CLOSE)
            assertEquals(card(tidy), focusedTag())
        }

    // ---- The keyboard -----------------------------------------------------------------

    @Test
    fun `AC-44 AC-49 the card the tick and Move are stops of their own for Tab right after each other`() =
        onPlan {
            val stops = setOf(card(tidy), tick(tidy), move(tidy))
            // The one before the others is where the first of them is read.
            val first = onAllNodes(anyOf(stops)).fetchSemanticsNodes().first()
            onNodeWithTag(first.config[SemanticsProperties.TestTag]).requestFocus()
            waitForIdle()
            val visited =
                List(stops.size) {
                    focusedTag().also { press(Key.Tab) }
                }
            assertEquals(stops, visited.toSet())
            assertFalse(focusedTag() in stops)
        }

    private fun anyOf(tags: Set<String>) = tags.map { hasTestTag(it) }.reduce { all, next -> all or next }

    @Test
    fun `AC-44 AC-49 Enter on each of the three does what a press does`() {
        val opened =
            mapOf(
                card(tidy) to HelperTags.DETAILS,
                tick(tidy) to HelperTags.MARK_NOTE,
                move(tidy) to HelperTags.MOVE_DIALOG,
            )
        opened.forEach { (stop, expected) ->
            onPlan {
                onNodeWithTag(stop).requestFocus()
                press(Key.Enter)
                assertEquals(listOf(expected), opened.values.filter { isShown(it) }, stop)
            }
        }
    }
}
