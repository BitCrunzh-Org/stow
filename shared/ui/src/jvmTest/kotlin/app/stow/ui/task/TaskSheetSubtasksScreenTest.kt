package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stow.ui.shownText
import app.stow.ui.task.SubtaskFixtures.FILL
import app.stow.ui.task.SubtaskFixtures.HANG
import app.stow.ui.task.SubtaskFixtures.LAUNDRY
import app.stow.ui.task.SubtaskFixtures.SORT
import app.stow.ui.task.SubtaskFixtures.rowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Spec 006 T-5, the task sheet's tick list and the "whole task done?" question (AC-9, AC-10, AC-11, AC-14) as
 * Compose UI tests on the JVM target. The sheet is stateless: it shows a `TaskSheetState` (see
 * [TaskSheetSubtasksFlowTest]) and reports taps ([RecordingTaskSheetActions]).
 *
 * API expected (names chosen here), package `app.stow.ui.task`:
 * - `interface SubtaskActions { fun tickSubtask(subtaskId: String); fun answerDone(done: Boolean) }`;
 *   `TaskSheetActions` and `app.stow.ui.next.NextActions` extend it.
 * - A tick list composable (plan: `SubtaskList`) shared by the task sheet and Next, under the title: one round
 *   tick per subtask in order, each a toggleable node (on while ticked) tagged `SubtaskTags.tick(subtaskId)`
 *   that also holds the subtask's title; a tap reports `tickSubtask(subtaskId)`. The list is tagged
 *   `SubtaskTags.LIST` and not drawn for a task without subtasks.
 * - The question (plan: "Er hele opgaven færdig?" dialog) while `askDone`: `SubtaskTags.DONE_QUESTION` with
 *   "Er hele opgaven færdig?", `SubtaskTags.DONE_YES` "Ja, færdig" (reports `answerDone(true)`) and
 *   `SubtaskTags.DONE_NOT_YET` "Ikke endnu" (reports `answerDone(false)`).
 * - `object SubtaskTags { LIST; fun tick(subtaskId: String); fun progress(occurrenceId: String); DONE_QUESTION;
 *    DONE_YES; DONE_NOT_YET }`.
 * - Danish strings in Compose resources: `subtask_done_question` ("Er hele opgaven færdig?"), `subtask_done_yes`
 *   ("Ja, færdig"), `subtask_done_not_yet` ("Ikke endnu"), `subtask_state_done` ("færdig") and
 *   `subtask_state_not_done` ("ikke færdig") for the screen reader (AC-14).
 */
@OptIn(ExperimentalTestApi::class)
class TaskSheetSubtasksScreenTest {
    private val actions = RecordingTaskSheetActions()
    private val taps: List<String> get() = actions.taps

    private val ticks =
        listOf(
            SubtaskTick(SORT.id, SORT.title, done = true),
            SubtaskTick(FILL.id, FILL.title, done = false),
            SubtaskTick(HANG.id, HANG.title, done = false),
        )

    private fun sheet(
        subtasks: List<SubtaskTick> = ticks,
        askDone: Boolean = false,
    ) = TaskSheetState(
        sheet = TaskSheet(rowOf(LAUNDRY), anchored = false, private = false, subtasks = subtasks),
        askDone = askDone,
    )

    private fun ComposeUiTest.show(state: TaskSheetState = sheet()) = setContent { TaskSheetView(state, actions) }

    private fun ComposeUiTest.tick(id: String): SemanticsNodeInteraction {
        val node = onNodeWithTag(SubtaskTags.tick(id))
        return node.performScrollTo()
    }

    private fun SemanticsNodeInteraction.top(): Dp = getUnclippedBoundsInRoot().top

    private fun SemanticsNodeInteraction.bottom(): Dp = getUnclippedBoundsInRoot().bottom

    // AC-9 and AC-10 the list

    @Test
    fun `AC-9 the task sheet lists every subtask with its title`() =
        runComposeUiTest {
            show()

            ticks.forEach { tick ->
                val shown = tick(tick.id).shownText()
                assertTrue(tick.title in shown, "tick ${tick.id} shows: $shown")
            }
        }

    @Test
    fun `AC-9 the subtasks are listed in the task's order under the title`() =
        runComposeUiTest {
            show()

            val title = onNodeWithTag(TaskSheetTags.TITLE).bottom()
            val tops = ticks.map { tick(it.id).top() }
            assertTrue(tops.first() >= title - 1.dp, "the first tick at ${tops.first()} is above the title at $title")
            assertEquals(tops.sorted(), tops, "ticks are not in order: $tops")
        }

    @Test
    fun `AC-9 a ticked subtask's tick is on and an unticked one's is off`() =
        runComposeUiTest {
            show()

            tick(SORT.id).assertIsOn()
            tick(FILL.id).assertIsOff()
            tick(HANG.id).assertIsOff()
        }

    @Test
    fun `AC-9 tapping a tick reports that subtask`() =
        runComposeUiTest {
            show()

            tick(FILL.id).performClick()

            assertEquals(listOf("tick s2"), taps)
        }

    @Test
    fun `AC-9 tapping a ticked subtask reports it too so it can be unticked`() =
        runComposeUiTest {
            show()

            tick(SORT.id).performClick()

            assertEquals(listOf("tick s1"), taps)
        }

    @Test
    fun `AC-10 a task without subtasks shows no tick list`() =
        runComposeUiTest {
            show(sheet(subtasks = emptyList()))

            onNodeWithTag(SubtaskTags.LIST, useUnmergedTree = true).assertDoesNotExist()
        }

    // AC-14 screen reader

    @Test
    fun `AC-14 a ticked subtask reads its title and faerdig`() =
        runComposeUiTest {
            show()

            val read = tick(SORT.id).spoken()
            assertTrue("Sortere tøj" in read, "reads: $read")
            assertTrue("færdig" in read, "reads: $read")
            assertFalse("ikke færdig" in read, "reads: $read")
        }

    @Test
    fun `AC-14 an unticked subtask reads its title and ikke faerdig`() =
        runComposeUiTest {
            show()

            val read = tick(FILL.id).spoken()
            assertTrue("Fylde maskinen" in read, "reads: $read")
            assertTrue("ikke færdig" in read, "reads: $read")
        }

    // AC-11 the question

    @Test
    fun `AC-11 no question shows while it is not asked`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SubtaskTags.DONE_QUESTION).assertDoesNotExist()
            onNodeWithTag(SubtaskTags.DONE_YES).assertDoesNotExist()
        }

    @Test
    fun `AC-11 the question reads Er hele opgaven faerdig with Ja faerdig and Ikke endnu`() =
        runComposeUiTest {
            show(sheet(askDone = true))

            assertTrue("Er hele opgaven færdig?" in onNodeWithTag(SubtaskTags.DONE_QUESTION).spoken())
            assertEquals("Ja, færdig", onNodeWithTag(SubtaskTags.DONE_YES).shownText())
            assertEquals("Ikke endnu", onNodeWithTag(SubtaskTags.DONE_NOT_YET).shownText())
        }

    @Test
    fun `AC-11 Ja faerdig reports the answer yes`() =
        runComposeUiTest {
            show(sheet(askDone = true))

            onNodeWithTag(SubtaskTags.DONE_YES).performClick()

            assertEquals(listOf("answer true"), taps)
        }

    @Test
    fun `AC-11 Ikke endnu reports the answer no`() =
        runComposeUiTest {
            show(sheet(askDone = true))

            onNodeWithTag(SubtaskTags.DONE_NOT_YET).performClick()

            assertEquals(listOf("answer false"), taps)
        }
}
