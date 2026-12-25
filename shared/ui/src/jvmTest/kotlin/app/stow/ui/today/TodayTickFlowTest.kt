package app.stow.ui.today

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.NextTask
import app.stow.client.views.TodayRow
import app.stow.domain.OccurrenceStatus
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.day
import app.stow.ui.week.WeekUiFixtures.on
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 003 T-43 in Today and a day opened from Week (AC-39a, with AC-25, AC-29a, AC-39 and AC-40): the tick on a card
 * can be taken back, over the real `LocalApply`. It is Tuesday 15 December 2026, 15:00 in Copenhagen; the gym at 10:00
 * was not marked and the car is washed on Thursday. That each tick stays its own 5 seconds is in [TodayTickTimeTest].
 *
 * API (names chosen here):
 * - `TodayState.ticked: Map<String, UndoOffer> = emptyMap()`: by occurrence id, the tasks that stay in their place
 *   with the tick shown, each with the mark that waits.
 * - `suspend fun TodayFlow.tickGone(offer: UndoOffer)`: the 5 seconds of that tick are over. The screen says so, as it
 *   says `undoGone` for the bar, so the flow needs no clock for it.
 * - `suspend fun TodayFlow.untick(row: TodayRow)`: a press on a tick that is shown. A mark that waits is taken out of
 *   the queue; for any other done task `UnmarkDone` is sent. `tick(row)` stays Done alone.
 *
 * Readings:
 * - The Undo bar is for the last action, as before. It goes when its own mark is taken back by the tick, and stays when
 *   it is another one's; Undo on the bar takes the tick away too, also when it comes too late.
 * - When the tick is pressed as the hold ends and the mark cannot be stopped any more, `UnmarkDone` is sent: the user
 *   wants the task undone either way.
 * - A second `tick` of a task already ticked, as by a double tap, sends nothing.
 * - The ticks are kept by the flow, so by the open view, as the Undo bar is. After leaving it and coming back the task
 *   is in Done, and its tick there sends `UnmarkDone`, which follows the mark in the queue.
 */
class TodayTickFlowTest {
    private val now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())

    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val dishes = openTask("dishes", "Opvask")
    private val laundry = openTask("laundry", "Vasketøj")
    private val gym = fixedTask("gym", "Træning", LocalTime(10, 0))
    private val car = openTask("car", "Vaske bil")
    private val vacuum = openTask("vacuum", "Støvsuge")
    private val windows = openTask("windows", "Pudse vinduer")
    private val queue =
        FakeQueue(
            copyWith(
                listOf(medicine, dishes, laundry, gym, car, vacuum, windows),
                listOf(medicine, dishes, laundry, gym).map { occurrenceOf(it) } +
                    listOf(
                        on(car, THURSDAY),
                        occurrenceOf(vacuum, OccurrenceStatus.DONE),
                        on(windows, day(-8)).copy(status = OccurrenceStatus.DONE),
                    ),
            ),
        ) { now }

    private fun flow(day: LocalDate? = null): TodayFlow {
        val snoozes = StoredSnoozes(store, TimeZone.of("Europe/Copenhagen"))
        return TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes, day)
    }

    private fun onToday(
        day: LocalDate? = null,
        test: suspend TodayFlow.() -> Unit,
    ) = runBlocking {
        with(flow(day)) {
            refresh()
            test()
        }
    }

    private fun TodayFlow.groups(): List<List<String>> =
        with(checkNotNull(state.value.today)) {
            listOf(earlierNotMarked, withTime, anyTime, done).map { group -> group.map { it.title } }
        }

    private fun TodayFlow.row(task: TaskDto): TodayRow =
        with(checkNotNull(state.value.today)) {
            (earlierNotMarked + withTime + anyTime + done).single { it.taskId == task.id }
        }

    private fun id(task: TaskDto) = "occ-" + task.id.removePrefix("task-")

    private fun markDone(
        number: Int,
        task: TaskDto,
        date: LocalDate = TODAY,
    ): Action = Action.MarkDone("action-$number", task.id, date)

    private fun unmarkDone(
        number: Int,
        task: TaskDto,
        date: LocalDate = TODAY,
    ): Action = Action.UnmarkDone("action-$number", task.id, date)

    private val before =
        listOf(listOf("Træning"), listOf("Medicin"), listOf("Opvask", "Vasketøj"), listOf("Støvsuge"))

    // ---- The five seconds ------------------------------------------------------------

    @Test
    fun `AC-39a a ticked task stays at its place with the tick shown and goes to Done when its time is over`() =
        onToday {
            tick(row(dishes))
            assertEquals(before, groups())
            assertEquals(mapOf(id(dishes) to UndoOffer("action-1")), state.value.ticked)
            assertEquals(UndoOffer("action-1"), state.value.undo)

            tickGone(UndoOffer("action-1"))
            assertEquals(listOf("Vasketøj"), groups()[2])
            assertEquals(listOf("Opvask", "Støvsuge"), groups()[3])
            assertEquals(emptyMap(), state.value.ticked)
            assertEquals(listOf(markDone(1, dishes)), queue.unsentActions)
        }

    @Test
    fun `AC-29a AC-39a a task with a time and a late one stay in their groups too`() =
        onToday {
            tick(row(medicine))
            tick(row(gym))
            assertEquals(before, groups())
            assertEquals(setOf(id(medicine), id(gym)), state.value.ticked.keys)

            tickGone(UndoOffer("action-1"))
            tickGone(UndoOffer("action-2"))
            assertEquals(listOf(emptyList(), emptyList()), groups().take(2))
        }

    @Test
    fun `AC-39a the task stays at its place also when the plan is synced meanwhile`() =
        onToday {
            tick(row(dishes))
            val bread = openTask("bread", "Bage brød")
            queue.arrive { it.copy(tasks = it.tasks + bread, occurrences = it.occurrences + occurrenceOf(bread)) }
            refresh()

            assertEquals(listOf("Bage brød", "Opvask", "Vasketøj"), groups()[2])
            assertEquals(setOf(id(dishes)), state.value.ticked.keys)
            assertEquals(listOf("Støvsuge"), groups()[3])
        }

    @Test
    fun `AC-39a pressing the tick again takes the mark out of the queue and the bar goes`() =
        onToday {
            tick(row(dishes))
            untick(row(dishes))

            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(1, queue.enqueued.size, "nothing else was sent")
            assertEquals(before, groups())
            assertEquals(emptyMap(), state.value.ticked)
            assertNull(state.value.undo)
        }

    @Test
    fun `AC-39 AC-39a Undo on the bar takes the tick away too`() =
        onToday {
            tick(row(dishes))
            undo()

            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(before, groups())
            assertEquals(emptyMap(), state.value.ticked)
        }

    @Test
    fun `AC-39a several ticks are taken back one by one and the bar stays for the last`() =
        onToday {
            listOf(dishes, laundry, medicine).forEach { tick(row(it)) }
            assertEquals(before, groups())

            untick(row(dishes))
            assertEquals(listOf(markDone(2, laundry), markDone(3, medicine)), queue.unsentActions)
            assertEquals(UndoOffer("action-3"), state.value.undo)

            undo()
            assertEquals(listOf(markDone(2, laundry)), queue.unsentActions)
            assertEquals(setOf(id(laundry)), state.value.ticked.keys)
            untick(row(laundry))
            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(before, groups())
        }

    @Test
    fun `AC-39a the time of one tick being over leaves the others as they are`() =
        onToday {
            tick(row(dishes))
            tick(row(laundry))
            tickGone(UndoOffer("action-1"))

            assertEquals(listOf("Vasketøj"), groups()[2])
            assertEquals(setOf(id(laundry)), state.value.ticked.keys)
            assertEquals(UndoOffer("action-2"), state.value.undo)
        }

    @Test
    fun `AC-39a a task ticked again has a new time of its own`() =
        onToday {
            tick(row(dishes))
            untick(row(dishes))
            tick(row(dishes))
            tickGone(UndoOffer("action-1"))

            assertEquals(mapOf(id(dishes) to UndoOffer("action-2")), state.value.ticked)
            assertEquals(before, groups())
        }

    @Test
    fun `AC-39a a double tap marks the task once`() =
        onToday {
            val row = row(dishes)
            tick(row)
            tick(row)
            assertEquals(listOf(markDone(1, dishes)), queue.enqueued)
            untick(row)
            assertEquals(emptyList(), queue.unsentActions)
        }

    @Test
    fun `AC-39a a press as the hold ends still takes the mark back`() =
        onToday {
            tick(row(dishes))
            queue.holdOver = true
            untick(row(dishes))

            assertEquals(listOf(markDone(1, dishes), unmarkDone(2, dishes)), queue.unsentActions)
            assertEquals(before, groups())
            assertEquals(emptyMap(), state.value.ticked)
            assertNull(state.value.undo)
        }

    @Test
    fun `AC-39a a task marked done elsewhere goes to Done at once`() =
        onToday {
            queue.enqueue(NextTask.done(row(dishes)))
            refresh()

            assertEquals(listOf("Opvask", "Støvsuge"), groups()[3])
            assertEquals(emptyMap(), state.value.ticked)
        }

    @Test
    fun `AC-39a after leaving Today and coming back the task is in Done and can be taken back there`() =
        onToday {
            tick(row(dishes))
            with(flow()) {
                refresh()
                assertEquals(listOf("Opvask", "Støvsuge"), groups()[3])
                untick(row(dishes))
                assertEquals(listOf(markDone(1, dishes), unmarkDone(2, dishes)), queue.unsentActions)
                assertEquals(before, groups())
            }
        }

    @Test
    fun `AC-30 AC-39a a day opened from Week keeps its ticked task and takes it back`() =
        onToday(THURSDAY) {
            tick(row(car))
            assertEquals(listOf("Vaske bil"), groups()[2])
            untick(row(car))
            assertEquals(emptyList(), queue.unsentActions)

            tick(row(car))
            tickGone(UndoOffer("action-2"))
            assertEquals(listOf("Vaske bil"), groups()[3])
            assertEquals(listOf(markDone(2, car, THURSDAY)), queue.unsentActions)
        }

    // ---- In Done ---------------------------------------------------------------------

    @Test
    fun `AC-39a the tick of a task in Done sends UnmarkDone and it is back in its group at once`() =
        onToday {
            untick(row(vacuum))

            assertEquals(listOf(unmarkDone(1, vacuum)), queue.enqueued)
            assertEquals(listOf("Opvask", "Vasketøj", "Støvsuge"), groups()[2])
            assertEquals(emptyList(), groups()[3])
            assertNull(state.value.undo, "the same tick marks it done again")
        }

    @Test
    fun `AC-39a AC-25a a task of Tidligere goes to Done and its tick there brings it back to Tidligere`() =
        onToday {
            tick(row(gym))
            tickGone(UndoOffer("action-1"))
            assertEquals(emptyList(), groups()[0])
            assertEquals(listOf("Støvsuge", "Træning"), groups()[3].sorted())

            untick(row(gym))
            assertEquals(listOf(markDone(1, gym), unmarkDone(2, gym)), queue.unsentActions)
            assertEquals(before, groups())
        }

    @Test
    fun `AC-39a the tick in Done leaves the bar of another task`() =
        onToday {
            tick(row(dishes))
            untick(row(vacuum))
            assertEquals(UndoOffer("action-1"), state.value.undo)
            assertEquals(setOf(id(dishes)), state.value.ticked.keys)
        }

    @Test
    fun `AC-39a nothing is sent for a task done longer ago than one can be marked late`() =
        onToday(day(-8)) {
            assertEquals(listOf("Pudse vinduer"), groups()[3])
            untick(row(windows))
            assertEquals(emptyList(), queue.enqueued)
        }
}
