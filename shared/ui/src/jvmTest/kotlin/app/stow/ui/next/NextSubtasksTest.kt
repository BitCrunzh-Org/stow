package app.stow.ui.next

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.api.NextDetailsDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.Next
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.shownText
import app.stow.ui.task.SubtaskFixtures.FILL
import app.stow.ui.task.SubtaskFixtures.HANG
import app.stow.ui.task.SubtaskFixtures.LAUNDRY
import app.stow.ui.task.SubtaskFixtures.SORT
import app.stow.ui.task.SubtaskFixtures.rowOf
import app.stow.ui.task.SubtaskFixtures.ticked
import app.stow.ui.task.SubtaskFixtures.withOccurrence
import app.stow.ui.task.SubtaskTags
import app.stow.ui.task.SubtaskTick
import app.stow.ui.task.spoken
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Spec 006 T-5, subtasks in the Next view (AC-10, with AC-9, AC-11 and AC-14): under the shown task's title,
 * each subtask with its tick, so the user can work through the steps there; no progress bar, since every
 * subtask and its state is already visible. The state holder on the JVM over [FakeQueue], the screen as
 * Compose UI tests.
 *
 * Today is Tuesday 15 December 2026, 15:00. Laundry ("Vasketøj", open for the day) is the only task, so Next
 * shows it; its steps are "Sortere tøj" (`s1`, ticked), "Fylde maskinen" (`s2`) and "Hænge op" (`s3`).
 *
 * API expected (names chosen here):
 * - `NextState.subtasks: List<SubtaskTick> = emptyList()` and `NextState.askDone: Boolean = false` (new last
 *   fields): the shown task's subtasks in order with their ticks (worked out with the shown task on every
 *   refresh and after each tick), and whether "Er hele opgaven færdig?" is showing.
 * - `NextFlow.tickSubtask(subtaskId: String)` and `NextFlow.answerDone(done: Boolean)` (suspend), as on the
 *   task sheet (see `TaskSheetSubtasksFlowTest`): "Ja, færdig" does what Done does (`MarkDone` with Undo).
 * - `NextActions` extends `app.stow.ui.task.SubtaskActions`; `NextScreen` draws the shared tick list and the
 *   question with the `SubtaskTags` of the task sheet.
 */
@OptIn(ExperimentalTestApi::class)
class NextSubtasksTest {
    private val now: Now = at(15, 0)
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val snoozes = StoredSnoozes(SqlDelightStore(DriverFactory().createDriver()), zone)

    private lateinit var queue: FakeQueue

    private fun flow(): NextFlow {
        val copy = copyWith(listOf(LAUNDRY), listOf(occurrenceOf(LAUNDRY).ticked("s1")))
        queue = FakeQueue(copy) { now }
        return NextFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes)
    }

    private suspend fun shown(): NextFlow {
        val flow = flow()
        flow.refresh()
        return flow
    }

    private fun NextFlow.tickOf(id: String): Boolean? =
        state.value.subtasks
            .firstOrNull { it.id == id }
            ?.done

    private fun mark(
        n: Int,
        subtaskId: String,
        done: Boolean,
    ): Action = Action.MarkSubtask("action-$n", LAUNDRY.id, TODAY, subtaskId, done)

    private val ticks =
        listOf(
            SubtaskTick(SORT.id, SORT.title, done = true),
            SubtaskTick(FILL.id, FILL.title, done = false),
            SubtaskTick(HANG.id, HANG.title, done = false),
        )

    // The state holder

    @Test
    fun `AC-10 Next lists the shown task's subtasks in order with their ticks`() =
        runBlocking<Unit> {
            val flow = shown()

            assertEquals(ticks, flow.state.value.subtasks)
        }

    @Test
    fun `AC-10 a shown task without subtasks lists none`() =
        runBlocking<Unit> {
            val plain = NextFixtures.openTask("dishes", "Opvask")
            queue = FakeQueue(NextFixtures.copyOf(plain)) { now }
            val flow = NextFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes)

            flow.refresh()

            assertEquals(emptyList(), flow.state.value.subtasks)
        }

    @Test
    fun `AC-9 ticking in Next sends MarkSubtask and shows the tick at once`() =
        runBlocking<Unit> {
            val flow = shown()

            flow.tickSubtask(FILL.id)

            assertEquals(listOf(mark(1, FILL.id, done = true)), queue.enqueued)
            assertEquals(true, flow.tickOf(FILL.id))
            assertEquals(
                "occ-laundry",
                flow.state.value.next
                    ?.task
                    ?.occurrenceId,
            )
        }

    @Test
    fun `AC-9 a second tap in Next unticks`() =
        runBlocking<Unit> {
            val flow = shown()

            flow.tickSubtask(FILL.id)
            flow.tickSubtask(FILL.id)

            assertEquals(mark(2, FILL.id, done = false), queue.enqueued.last())
            assertEquals(false, flow.tickOf(FILL.id))
        }

    @Test
    fun `AC-11 ticking the last subtask in Next asks whether the whole task is done`() =
        runBlocking<Unit> {
            val flow = shown()

            flow.tickSubtask(FILL.id)
            assertFalse(flow.state.value.askDone)
            flow.tickSubtask(HANG.id)

            assertTrue(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 Ja faerdig in Next marks the task done with Undo`() =
        runBlocking<Unit> {
            val flow = shown()
            flow.tickSubtask(FILL.id)
            flow.tickSubtask(HANG.id)

            flow.answerDone(true)

            assertEquals(Action.MarkDone("action-3", LAUNDRY.id, TODAY), queue.enqueued.last())
            val status =
                queue.plan.value
                    ?.occurrences
                    ?.single()
                    ?.status
            assertEquals(OccurrenceStatus.DONE, status)
            assertEquals(UndoOffer("action-3"), flow.state.value.undo)
            assertFalse(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 Ikke endnu in Next sends nothing and keeps the task shown`() =
        runBlocking<Unit> {
            val flow = shown()
            flow.tickSubtask(FILL.id)
            flow.tickSubtask(HANG.id)

            flow.answerDone(false)

            assertEquals(2, queue.enqueued.size)
            assertFalse(flow.state.value.askDone)
            assertEquals(
                "occ-laundry",
                flow.state.value.next
                    ?.task
                    ?.occurrenceId,
            )
        }

    @Test
    fun `AC-11 the last tick arriving through sync never asks in Next`() =
        runBlocking<Unit> {
            val flow = shown()

            queue.arrive { it.withOccurrence("occ-laundry") { occ -> occ.ticked("s1", "s2", "s3") } }
            flow.refresh()

            assertFalse(flow.state.value.askDone)
            assertEquals(true, flow.tickOf(HANG.id))
        }

    // The screen

    private val taps = mutableListOf<String>()

    private val actions =
        object : NextActions {
            override fun done() {
                taps += "done"
            }

            override fun postpone() {
                taps += "postpone"
            }

            override fun closePostpone() = Unit

            override fun later(minutes: Int) = Unit

            override fun pickTime(time: LocalTime) = Unit

            override fun anotherDay() = Unit

            override fun skip() = Unit

            override fun undo() = Unit

            override fun undoGone() = Unit

            override fun tickSubtask(subtaskId: String) {
                taps += "tick $subtaskId"
            }

            override fun answerDone(done: Boolean) {
                taps += "answer $done"
            }
        }

    private fun state(
        subtasks: List<SubtaskTick> = ticks,
        askDone: Boolean = false,
    ) = NextState(
        next = Next(rowOf(LAUNDRY), null, null, NextDetailsDto()),
        subtasks = subtasks,
        askDone = askDone,
    )

    private fun ComposeUiTest.show(state: NextState = state()) = setContent { NextScreen(state, actions) }

    private fun ComposeUiTest.tick(id: String): SemanticsNodeInteraction {
        val node = onNodeWithTag(SubtaskTags.tick(id))
        return node.performScrollTo()
    }

    @Test
    fun `AC-10 Next shows each subtask with its tick under the task's title in order`() =
        runComposeUiTest {
            show()

            val title = onNodeWithTag(NextTags.TITLE).getUnclippedBoundsInRoot().bottom
            val tops = ticks.map { tick(it.id).getUnclippedBoundsInRoot().top }
            assertTrue(tops.first() >= title - 1.dp, "the first tick at ${tops.first()} is above the title at $title")
            assertEquals(tops.sorted(), tops, "ticks are not in order: $tops")
            ticks.forEach { assertTrue(it.title in tick(it.id).shownText()) }
        }

    @Test
    fun `AC-10 Next shows which subtasks are ticked`() =
        runComposeUiTest {
            show()

            tick(SORT.id).assertIsOn()
            tick(FILL.id).assertIsOff()
        }

    @Test
    fun `AC-10 Next shows no progress bar`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SubtaskTags.progress("occ-laundry"), useUnmergedTree = true).assertDoesNotExist()
            val bars = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
            onAllNodes(bars, useUnmergedTree = true).assertCountEquals(0)
        }

    @Test
    fun `AC-10 a shown task without subtasks shows no tick list in Next`() =
        runComposeUiTest {
            show(state(subtasks = emptyList()))

            onNodeWithTag(SubtaskTags.LIST, useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `AC-9 tapping a tick in Next reports that subtask`() =
        runComposeUiTest {
            show()

            tick(HANG.id).performClick()

            assertEquals(listOf("tick s3"), taps)
        }

    @Test
    fun `AC-14 a tick in Next reads its title and its state`() =
        runComposeUiTest {
            show()

            val read = tick(HANG.id).spoken()
            assertTrue("Hænge op" in read && "ikke færdig" in read, "reads: $read")
        }

    @Test
    fun `AC-11 Next asks Er hele opgaven faerdig and reports the answers`() =
        runComposeUiTest {
            show(state(askDone = true))

            assertTrue("Er hele opgaven færdig?" in onNodeWithTag(SubtaskTags.DONE_QUESTION).spoken())
            onNodeWithTag(SubtaskTags.DONE_NOT_YET).performClick()

            assertEquals(listOf("answer false"), taps)
        }
}
