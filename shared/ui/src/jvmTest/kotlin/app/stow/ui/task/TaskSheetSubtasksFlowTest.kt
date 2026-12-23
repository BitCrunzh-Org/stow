package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.SubtaskDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.subtasksDone
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.next.UndoOffer
import app.stow.ui.task.SubtaskFixtures.FILL
import app.stow.ui.task.SubtaskFixtures.HANG
import app.stow.ui.task.SubtaskFixtures.LAUNDRY
import app.stow.ui.task.SubtaskFixtures.SORT
import app.stow.ui.task.SubtaskFixtures.rowOf
import app.stow.ui.task.SubtaskFixtures.ticked
import app.stow.ui.task.SubtaskFixtures.withOccurrence
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spec 006 T-5, the task sheet's ticks and the "whole task done?" question (AC-9, AC-11), on the JVM over
 * [FakeQueue] (the real `LocalApply` over a server copy with plan settings; [FakeQueue.arrive] is a sync pull).
 *
 * Today is Tuesday 15 December 2026, 15:00 in Copenhagen; late marking is allowed for 7 days. The plan:
 * - laundry ("Vasketøj", Planned today) with "Sortere tøj" (`s1`, already ticked), "Fylde maskinen" (`s2`) and
 *   "Hænge op" (`s3`);
 * - a diary ("Dagbog", Planned today) without subtasks;
 * - gym ("Træning", Missed yesterday) with "Pakke taske" (`g1`, ticked) and "Gå derhen" (`g2`);
 * - a walk ("Gåtur", already Done today) with "Finde sko" (`w1`, ticked) and "Gå ud" (`w2`).
 *
 * API expected (names chosen here), package `app.stow.ui.task`:
 * - `data class SubtaskTick(id: String, title: String, done: Boolean)`: one subtask as a tick list shows it.
 * - `TaskSheet.subtasks: List<SubtaskTick> = emptyList()` (new last field): the open occurrence's subtasks in
 *   the task's order with their ticks, read from the shown plan when the sheet opens and again after each tick.
 * - `TaskSheetState.askDone: Boolean = false` (new last field): "Er hele opgaven færdig?" is showing.
 * - `TaskSheetFlow.tickSubtask(subtaskId: String)` (suspend): sends `MarkSubtask(taskId, repeatDate, subtaskId,
 *   done)` with `done` the opposite of the tick as the plan shows it now, keeps the sheet open, and sets
 *   `askDone` when it ticked the last unticked subtask of a Planned occurrence.
 * - `TaskSheetFlow.answerDone(done: Boolean)` (suspend): "Ja, færdig" (true) does what Done does (`MarkDone`,
 *   Undo bar, sheet closes); "Ikke endnu" (false) only closes the question. Both clear `askDone`; with no
 *   question showing it does nothing.
 * - `TaskSheetFlow.refresh()` (may be suspend): reads the open sheet's ticks again from the shown plan (a sync
 *   pull); it never asks the question.
 *
 * Readings chosen:
 * - Ticks follow `LocalApply` and the server (AC-3): on an occurrence that is not Planned and not Missed
 *   within the late-marking limit (here the Done walk) a tap sends nothing, so it can never ask; on a Missed
 *   occurrence within the limit the tick is sent, but the question is not asked (AC-11 says Planned only).
 * - "Last unticked" is judged on the shown plan after the tick, so ticks that came through sync count.
 */
class TaskSheetSubtasksFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val now: Now = at(15, 0)
    private val yesterday: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)
    private val snoozes = StoredSnoozes(SqlDelightStore(DriverFactory().createDriver()), zone)

    private val diary = openTask("diary", "Dagbog")
    private val gymSteps = listOf(SubtaskDto("g1", "Pakke taske"), SubtaskDto("g2", "Gå derhen"))
    private val gym = openTask("gym", "Træning").copy(subtasks = gymSteps)
    private val walkSteps = listOf(SubtaskDto("w1", "Finde sko"), SubtaskDto("w2", "Gå ud"))
    private val walk = openTask("walk", "Gåtur").copy(subtasks = walkSteps)

    private lateinit var queue: FakeQueue

    private fun flow(): TaskSheetFlow {
        val occurrences =
            listOf(
                occurrenceOf(LAUNDRY).ticked("s1"),
                occurrenceOf(diary),
                occurrenceOf(gym, OccurrenceStatus.MISSED).copy(repeatDate = yesterday, date = yesterday).ticked("g1"),
                occurrenceOf(walk, OccurrenceStatus.DONE).ticked("w1"),
            )
        queue = FakeQueue(copyWith(listOf(LAUNDRY, diary, gym, walk), occurrences)) { now }
        return TaskSheetFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes, {}, {})
    }

    private fun openLaundry(): TaskSheetFlow {
        val flow = flow()
        flow.open(rowOf(LAUNDRY))
        return flow
    }

    private fun TaskSheetFlow.ticks(): List<SubtaskTick> = assertNotNull(state.value.sheet).subtasks

    private fun TaskSheetFlow.tickOf(id: String): Boolean? = ticks().firstOrNull { it.id == id }?.done

    private fun mark(
        n: Int,
        subtaskId: String,
        done: Boolean,
    ): Action = Action.MarkSubtask("action-$n", LAUNDRY.id, TODAY, subtaskId, done)

    private fun ShownPlan?.statusOf(occurrenceId: String): OccurrenceStatus? =
        this?.occurrences?.firstOrNull { it.id == occurrenceId }?.status

    // AC-9 the list

    @Test
    fun `AC-9 the task sheet lists the task's subtasks in order with their ticks`() {
        val flow = openLaundry()

        val expected =
            listOf(
                SubtaskTick(SORT.id, SORT.title, done = true),
                SubtaskTick(FILL.id, FILL.title, done = false),
                SubtaskTick(HANG.id, HANG.title, done = false),
            )
        assertEquals(expected, flow.ticks())
    }

    @Test
    fun `AC-9 a task without subtasks lists none`() {
        val flow = flow()

        flow.open(rowOf(diary))

        assertEquals(emptyList(), flow.ticks())
    }

    // AC-9 ticking

    @Test
    fun `AC-9 ticking a subtask sends MarkSubtask for that occurrence at once`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(FILL.id)

            assertEquals(listOf(mark(1, FILL.id, done = true)), queue.enqueued)
        }

    @Test
    fun `AC-9 a tick is shown at once and the sheet stays open`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(FILL.id)

            assertEquals(true, flow.tickOf(FILL.id))
            assertEquals(setOf(SORT.id, FILL.id), queue.plan.value?.subtasksDone(LAUNDRY.id, TODAY))
        }

    @Test
    fun `AC-9 a second tap unticks the subtask`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(FILL.id)
            flow.tickSubtask(FILL.id)

            assertEquals(listOf(mark(1, FILL.id, done = true), mark(2, FILL.id, done = false)), queue.enqueued)
            assertEquals(false, flow.tickOf(FILL.id))
        }

    @Test
    fun `AC-9 tapping a subtask that is already ticked unticks it`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(SORT.id)

            assertEquals(listOf(mark(1, SORT.id, done = false)), queue.enqueued)
            assertEquals(false, flow.tickOf(SORT.id))
        }

    @Test
    fun `AC-9 a tick never marks the main task and offers no Undo`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(FILL.id)

            assertEquals(OccurrenceStatus.PLANNED, queue.plan.value.statusOf("occ-laundry"))
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-9 a tick on a task Missed yesterday within the late-marking limit is sent for its repeat date`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.open(rowOf(gym, yesterday))

            flow.tickSubtask("g2")

            assertEquals(listOf<Action>(Action.MarkSubtask("action-1", gym.id, yesterday, "g2", true)), queue.enqueued)
        }

    @Test
    fun `AC-9 a tick on a time of the task that is already Done is refused and sends nothing`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.open(rowOf(walk))

            flow.tickSubtask("w2")

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(false, flow.tickOf("w2"))
        }

    @Test
    fun `AC-9 a subtask the task no longer has sends nothing`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask("gone")

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-9 a tick that arrives through sync shows on refresh`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            queue.arrive { it.withOccurrence("occ-laundry") { occ -> occ.ticked("s1", "s3") } }
            flow.refresh()

            assertEquals(true, flow.tickOf(HANG.id))
            assertEquals(emptyList(), queue.enqueued)
        }

    // AC-11 the question

    @Test
    fun `AC-11 ticking the last unticked subtask of a Planned task asks whether the whole task is done`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(FILL.id)
            assertFalse(flow.state.value.askDone, "one subtask is still unticked")
            flow.tickSubtask(HANG.id)

            assertTrue(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 the question itself sends nothing and marks nothing`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(FILL.id)
            flow.tickSubtask(HANG.id)

            assertEquals(listOf(mark(1, FILL.id, true), mark(2, HANG.id, true)), queue.enqueued)
            assertEquals(OccurrenceStatus.PLANNED, queue.plan.value.statusOf("occ-laundry"))
        }

    @Test
    fun `AC-11 unticking never asks`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.tickSubtask(SORT.id)

            assertFalse(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 Ja faerdig marks the main task done as Done does with Undo`() =
        runBlocking<Unit> {
            val flow = openLaundry()
            flow.tickSubtask(FILL.id)
            flow.tickSubtask(HANG.id)

            flow.answerDone(true)

            assertEquals(Action.MarkDone("action-3", LAUNDRY.id, TODAY), queue.enqueued.last())
            assertEquals(OccurrenceStatus.DONE, queue.plan.value.statusOf("occ-laundry"))
            assertEquals(UndoOffer("action-3"), flow.state.value.undo)
            assertFalse(flow.state.value.askDone)
            assertNull(flow.state.value.sheet)
        }

    @Test
    fun `AC-11 Ikke endnu sends nothing and only closes the question`() =
        runBlocking<Unit> {
            val flow = openLaundry()
            flow.tickSubtask(FILL.id)
            flow.tickSubtask(HANG.id)

            flow.answerDone(false)

            assertEquals(2, queue.enqueued.size)
            assertFalse(flow.state.value.askDone)
            assertNotNull(flow.state.value.sheet)
            assertEquals(OccurrenceStatus.PLANNED, queue.plan.value.statusOf("occ-laundry"))
        }

    @Test
    fun `AC-11 after Ikke endnu an untick and a new tick ask again`() =
        runBlocking<Unit> {
            val flow = openLaundry()
            flow.tickSubtask(FILL.id)
            flow.tickSubtask(HANG.id)
            flow.answerDone(false)

            flow.tickSubtask(HANG.id)
            assertFalse(flow.state.value.askDone, "the untick does not ask")
            flow.tickSubtask(HANG.id)

            assertTrue(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 an answer with no question showing does nothing`() =
        runBlocking<Unit> {
            val flow = openLaundry()

            flow.answerDone(true)

            assertEquals(emptyList(), queue.enqueued)
            assertNotNull(flow.state.value.sheet)
        }

    @Test
    fun `AC-11 ticking the last subtask of a task Missed yesterday does not ask`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.open(rowOf(gym, yesterday))

            flow.tickSubtask("g2")

            assertEquals(1, queue.enqueued.size)
            assertFalse(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 when the task is already Done ticking never asks`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.open(rowOf(walk))

            flow.tickSubtask("w2")

            assertFalse(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 the last tick arriving through sync never asks`() =
        runBlocking<Unit> {
            val flow = openLaundry()
            flow.tickSubtask(FILL.id)

            queue.arrive { it.withOccurrence("occ-laundry") { occ -> occ.ticked("s1", "s2", "s3") } }
            flow.refresh()

            assertFalse(flow.state.value.askDone)
            assertEquals(true, flow.tickOf(HANG.id))
        }

    @Test
    fun `AC-11 the user's own last tick asks also when the other ticks came through sync`() =
        runBlocking<Unit> {
            val flow = openLaundry()
            queue.arrive { it.withOccurrence("occ-laundry") { occ -> occ.ticked("s1", "s2") } }
            flow.refresh()

            flow.tickSubtask(HANG.id)

            assertTrue(flow.state.value.askDone)
        }

    @Test
    fun `AC-11 a subtask unticked through sync means the user's tick is not the last`() =
        runBlocking<Unit> {
            val flow = openLaundry()
            queue.arrive { it.withOccurrence("occ-laundry") { occ -> occ.ticked() } }

            flow.tickSubtask(FILL.id)
            flow.tickSubtask(HANG.id)

            assertFalse(flow.state.value.askDone, "Sortere tøj was unticked elsewhere")
        }
}
