package app.stow.ui.week

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.client.views.NextTask
import app.stow.client.views.TodayRow
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.on
import app.stow.ui.week.WeekUiFixtures.waiting
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 003 T-43 in Week (AC-39a, with AC-29a, AC-30, AC-32 and AC-39): a ticked task stays on its day for its 5
 * seconds and can be taken back by its own tick. Today is Tuesday 15 December 2026, 15:00 in Copenhagen.
 *
 * API (names chosen here): as in Today, `WeekState.ticked: Map<String, UndoOffer>`, `suspend fun WeekFlow.untick(row)`
 * and `suspend fun WeekFlow.tickGone(offer)`. `done(row)` stays Done alone. The readings are those of
 * `TodayTickFlowTest`; when the time is over the task leaves the list, as Week has no Done.
 */
class WeekTickFlowTest {
    private val now = at(15, 0)
    private val dishes = openTask("dishes", "Opvask")
    private val laundry = openTask("laundry", "Vasketøj")
    private val car = openTask("car", "Vaske bil")
    private val garden = openTask("garden", "Vande have")
    private val mowing = openTask("mowing", "Slå græs")
    private val queue =
        FakeQueue(
            copyWith(
                listOf(dishes, laundry, car, garden, mowing),
                listOf(occurrenceOf(dishes), occurrenceOf(laundry), on(car, THURSDAY), on(garden, THURSDAY)) +
                    waiting(mowing, LocalDateTime(2026, 12, 12, 9, 0)),
            ),
        ) { now }

    private fun onWeek(test: suspend WeekFlow.() -> Unit) =
        runBlocking {
            with(WeekFlow(queue.plan, { now }, queue::enqueue, queue::cancel)) {
                refresh()
                test()
            }
        }

    private fun WeekFlow.rows(): List<TodayRow> = checkNotNull(state.value.week).days.flatMap { it.rows }

    private fun WeekFlow.row(task: TaskDto) = rows().single { it.taskId == task.id }

    private fun WeekFlow.titles() = rows().map { it.title }

    private val before = listOf("Opvask", "Vasketøj", "Vaske bil", "Vande have")

    @Test
    fun `AC-39a a ticked task stays at its place on its day and leaves the list when its time is over`() =
        onWeek {
            done(row(car))
            assertEquals(before, titles())
            assertEquals(mapOf("occ-car" to UndoOffer("action-1")), state.value.ticked)

            queue.arrive { it.copy(occurrences = it.occurrences.reversed()) }
            refresh()
            assertEquals(before, titles())

            tickGone(UndoOffer("action-1"))
            assertEquals(before - "Vaske bil", titles())
            assertEquals(emptyMap(), state.value.ticked)
            assertEquals(1, queue.unsentActions.size)
        }

    @Test
    fun `AC-39a several ticks are taken back one by one and nothing is sent`() =
        onWeek {
            done(row(dishes))
            done(row(car))
            untick(row(dishes))
            assertEquals(listOf<Action>(Action.MarkDone("action-2", car.id, THURSDAY)), queue.unsentActions)
            assertEquals(UndoOffer("action-2"), state.value.undo)

            untick(row(car))
            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(2, queue.enqueued.size)
            assertEquals(before, titles())
            assertEquals(emptyMap(), state.value.ticked)
            assertNull(state.value.undo)
        }

    @Test
    fun `AC-39 AC-39a Undo on the bar takes the tick away too`() =
        onWeek {
            done(row(car))
            undo()
            assertEquals(emptyMap(), state.value.ticked)
            assertEquals(before, titles())
        }

    @Test
    fun `AC-39a a double tap marks the task once`() =
        onWeek {
            val row = row(car)
            done(row)
            done(row)
            assertEquals(1, queue.enqueued.size)
        }

    @Test
    fun `AC-39a a press as the hold ends still takes the mark back`() =
        onWeek {
            done(row(dishes))
            queue.holdOver = true
            untick(row(dishes))

            assertEquals(Action.UnmarkDone("action-2", dishes.id, TODAY), queue.unsentActions.last())
            assertEquals(before, titles())
            assertEquals(emptyMap(), state.value.ticked)
        }

    @Test
    fun `AC-32 AC-39a letting a waiting task go leaves the ticks as they are`() =
        onWeek {
            done(row(car))
            letGo(state.value.waiting.single())
            assertEquals(UndoOffer("action-2"), state.value.undo)
            undo()
            assertEquals(setOf("occ-car"), state.value.ticked.keys)
            assertEquals(before, titles())
        }

    @Test
    fun `AC-39a a task marked done elsewhere leaves the list at once`() =
        onWeek {
            queue.enqueue(NextTask.done(row(car)))
            refresh()
            assertEquals(before - "Vaske bil", titles())
        }
}
