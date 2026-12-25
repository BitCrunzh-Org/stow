package app.stow.ui.week

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.client.views.TodayRow
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.on
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 003 T-41 (AC-29a, AC-39): the round tick in Week, over the real `LocalApply`. Today is Tuesday 15 December
 * 2026, 15:00 in Copenhagen; the car is washed on Thursday.
 *
 * API: `WeekFlow` gains `suspend fun done(row: TodayRow)`, which sends Done for that time of the task and offers the
 * Undo that letting a waiting task go has: `WeekState.undo`, `undo()` and `undoGone()`.
 *
 * That the task stays on its day until `tickGone` (AC-39a, T-43) is in [WeekTickFlowTest].
 */
class WeekDoneFlowTest {
    private val now = at(15, 0)
    private val laundry = openTask("laundry", "Vasketøj")
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val car = openTask("car", "Vaske bil")
    private val queue =
        FakeQueue(
            copyWith(
                listOf(laundry, medicine, car),
                listOf(occurrenceOf(laundry), occurrenceOf(medicine), on(car, FRIDAY).copy(date = THURSDAY)),
            ),
        ) { now }

    private fun onWeek(test: suspend WeekFlow.() -> Unit) =
        runBlocking {
            val flow = WeekFlow(queue.plan, { now }, queue::enqueue, queue::cancel)
            flow.refresh()
            flow.test()
        }

    private fun WeekFlow.rows(): List<TodayRow> =
        checkNotNull(state.value.week)
            .days
            .flatMap { it.rows }

    private fun WeekFlow.row(task: TaskDto) = rows().single { it.taskId == task.id }

    private fun WeekFlow.titles() = rows().map { it.title }.toSet()

    @Test
    fun `AC-29a the tick marks that time of the task done and it leaves its day when its time is over`() =
        onWeek {
            done(row(car))
            tickGone(UndoOffer("action-1"))

            assertEquals(listOf<Action>(Action.MarkDone("action-1", car.id, FRIDAY)), queue.enqueued)
            assertEquals(setOf("Vasketøj", "Medicin"), titles())
        }

    @Test
    fun `AC-29a an Anchored task can be marked done where it is`() =
        onWeek {
            done(row(medicine))

            assertEquals(listOf<Action>(Action.MarkDone("action-1", medicine.id, TODAY)), queue.enqueued)
            assertNull(state.value.ask)
        }

    @Test
    fun `AC-29a AC-39 the tick offers Undo which brings the task back`() =
        onWeek {
            done(row(laundry))
            assertEquals(UndoOffer("action-1"), state.value.undo)

            undo()
            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(setOf("Vasketøj", "Medicin", "Vaske bil"), titles())
            assertNull(state.value.undo)
        }

    @Test
    fun `AC-29a AC-39 when the time for Undo is over the task stays done`() =
        onWeek {
            done(row(laundry))
            undoGone()
            tickGone(UndoOffer("action-1"))

            assertNull(state.value.undo)
            assertEquals(1, queue.unsentActions.size)
            assertEquals(setOf("Medicin", "Vaske bil"), titles())
        }

    @Test
    fun `AC-29a AC-39 Undo after two ticks takes back the last one`() =
        onWeek {
            done(row(laundry))
            done(row(car))
            assertEquals(UndoOffer("action-2"), state.value.undo)

            undo()
            tickGone(UndoOffer("action-1"))
            assertEquals(setOf("Medicin", "Vaske bil"), titles())
        }
}
