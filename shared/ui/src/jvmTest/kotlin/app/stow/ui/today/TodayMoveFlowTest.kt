package app.stow.ui.today

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.OccurrenceStatus
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.day
import app.stow.ui.week.WeekUiFixtures.on
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 003 T-41 (AC-29a, with AC-31 and AC-40): Move on a card of Today and of a day opened from Week, over the real
 * `LocalApply`. Today is Tuesday 15 December 2026, 15:00 in Copenhagen; the week goes to Monday the 21st.
 *
 * API: `TodayFlow` gains `fun moveChoice(row: TodayRow)`, `suspend fun chooseDay(date: LocalDate)` and
 * `fun closeDayChoice()`, as `WeekFlow` has them, with the open choice in `TodayState.dayChoice`. The move itself is
 * that of `WeekModel.drag`.
 *
 * Readings:
 * - The days are those of the week Week shows, today first, but the day the task is on; for a task of an earlier day
 *   that is all seven (T-44).
 * - An Anchored task has no Move here, so there is no question about unanchoring it either: no choice opens, and one
 *   that was open when the task was anchored elsewhere moves nothing.
 * - A Missed task is one that was Anchored. When it is not any more it can be moved, as the server allows.
 */
class TodayMoveFlowTest {
    private val now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())
    private val monday: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)
    private val sunday: LocalDate = TODAY.minus(2, DateTimeUnit.DAY)

    private val laundry = openTask("laundry", "Vasketøj")
    private val dentist = fixedTask("dentist", "Tandlæge", LocalTime(16, 0))
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val car = openTask("car", "Vaske bil")
    private val gym = openTask("gym", "Træning")
    private val pills = openTask("pills", "Vitaminer")

    private val queue =
        FakeQueue(
            copyWith(
                listOf(laundry, dentist, medicine, car, gym, pills),
                listOf(
                    occurrenceOf(laundry),
                    occurrenceOf(dentist),
                    occurrenceOf(medicine),
                    on(car, THURSDAY),
                    on(gym, monday).copy(repeatDate = sunday),
                    on(pills, monday).copy(status = OccurrenceStatus.MISSED),
                ),
            ),
        ) { now }

    /** Runs [test] on Today, or on the [day] opened from Week. */
    private fun onDay(
        day: LocalDate? = null,
        test: suspend TodayFlow.() -> Unit,
    ) = runBlocking {
        val snoozes = StoredSnoozes(store, TimeZone.of("Europe/Copenhagen"))
        val flow = TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes, day)
        flow.refresh()
        flow.test()
    }

    private fun TodayFlow.today(): Today = assertNotNull(state.value.today)

    private fun Today.open() = withTime + anyTime

    private fun TodayFlow.row(task: TaskDto): TodayRow {
        val rows = today().open() + today().earlierNotMarked
        return rows.single { it.taskId == task.id }
    }

    private fun TodayFlow.days(): List<LocalDate>? = state.value.dayChoice?.days

    private fun moveTo(
        date: LocalDate,
        task: TaskDto,
        repeatDate: LocalDate = TODAY,
    ) = listOf<Action>(Action.MoveByHand("action-1", task.id, repeatDate, date, task.time))

    @Test
    fun `AC-29a Move offers the week's other days and sends nothing before one is chosen`() =
        onDay {
            moveChoice(row(laundry))

            assertEquals((1..6).map { day(it) }, days())
            assertEquals(
                "Vasketøj",
                state.value.dayChoice
                    ?.row
                    ?.title,
            )
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-29a the chosen day moves the task by hand and it leaves Today`() =
        onDay {
            moveChoice(row(laundry))
            chooseDay(FRIDAY)

            assertEquals(moveTo(FRIDAY, laundry), queue.enqueued)
            assertNull(state.value.dayChoice)
            assertTrue(today().open().none { it.taskId == laundry.id })
        }

    @Test
    fun `AC-29a AC-31 a task with a time keeps it on the chosen day`() =
        onDay {
            moveChoice(row(dentist))
            chooseDay(THURSDAY)

            assertEquals(moveTo(THURSDAY, dentist), queue.enqueued)
        }

    @Test
    fun `AC-29a closing the day choice sends nothing`() =
        onDay {
            moveChoice(row(laundry))
            closeDayChoice()
            assertNull(state.value.dayChoice)

            chooseDay(FRIDAY)
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-29a an Anchored task opens no day choice`() =
        onDay {
            moveChoice(row(medicine))

            assertNull(state.value.dayChoice)
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-29a a task anchored while the day choice is open stays where it is`() =
        onDay {
            moveChoice(row(laundry))
            queue.arrive { copy ->
                copy.copy(tasks = copy.tasks.map { if (it.id == laundry.id) it.copy(anchored = true) else it })
            }
            chooseDay(FRIDAY)

            assertEquals(emptyList(), queue.enqueued)
            assertNull(state.value.dayChoice)
            assertEquals(TODAY, row(laundry).date)
        }

    @Test
    fun `AC-29a a task done elsewhere while the day choice is open is not moved`() =
        onDay {
            moveChoice(row(laundry))
            queue.arrive { copy ->
                val done = occurrenceOf(laundry, OccurrenceStatus.DONE)
                copy.copy(occurrences = copy.occurrences.map { if (it.id == done.id) done else it })
            }
            chooseDay(FRIDAY)

            assertEquals(emptyList(), queue.enqueued)
            assertNull(state.value.dayChoice)
        }

    @Test
    fun `AC-29a a day opened from Week offers today and the other days but its own`() =
        onDay(THURSDAY) {
            moveChoice(row(car))
            assertEquals(listOf(0, 1, 3, 4, 5, 6).map { day(it) }, days())

            chooseDay(TODAY)
            assertEquals(moveTo(TODAY, car, repeatDate = THURSDAY), queue.enqueued)
            assertEquals(emptyList(), today().open())
        }

    @Test
    fun `AC-29a AC-40 a task not marked on an earlier day can be moved to today or a later day`() =
        onDay {
            showDay(monday)
            moveChoice(row(gym))
            assertEquals((0..6).map { day(it) }, days())

            chooseDay(TODAY)
            assertEquals(moveTo(TODAY, gym, repeatDate = sunday), queue.enqueued)
            assertTrue(today().earlierNotMarked.none { it.taskId == gym.id })
            showToday()
            assertTrue(today().open().any { it.taskId == gym.id })
        }

    @Test
    fun `AC-29a AC-25a a task of Tidligere can be moved to a later day and leaves the group`() =
        onDay {
            val run = fixedTask("run", "Løbetur", LocalTime(9, 0))
            queue.arrive { it.copy(tasks = it.tasks + run, occurrences = it.occurrences + occurrenceOf(run)) }
            refresh()
            assertEquals(listOf("Løbetur"), today().earlierNotMarked.map { it.title })

            moveChoice(row(run))
            assertEquals((1..6).map { day(it) }, days())
            chooseDay(FRIDAY)
            assertEquals(moveTo(FRIDAY, run), queue.enqueued)
            assertEquals(emptyList(), today().earlierNotMarked)
        }

    @Test
    fun `AC-29a AC-40 a Missed task that is not Anchored any more can be moved too`() =
        onDay {
            showDay(monday)
            moveChoice(row(pills))
            chooseDay(FRIDAY)

            assertEquals(moveTo(FRIDAY, pills, repeatDate = monday), queue.enqueued)
            assertTrue(today().earlierNotMarked.none { it.taskId == pills.id })
        }
}
