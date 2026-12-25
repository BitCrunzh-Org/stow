package app.stow.ui.today

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.ServerCopy
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.DayPlace
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Now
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
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.day
import app.stow.ui.week.WeekUiFixtures.on
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-44 going to other days from Today (spec 003 AC-40, with AC-25a, AC-30 and AC-39a), over the real `LocalApply` with
 * the default plan settings: 7 days of late marking and 14 days planned ahead. It is Tuesday 15 December 2026, 15:00.
 * What a day holds is in `TodayOtherDaysTest` (`shared/client`), Done and Skip there in [TodayEarlierFlowTest], and
 * Move in [TodayMoveFlowTest].
 *
 * API (names chosen here), on [TodayFlow]:
 * - `suspend fun showDay(date: LocalDate)` shows that day; the arrows give it `Today.dayBefore` and `Today.dayAfter`.
 * - `suspend fun showToday()`: today again, which is then followed past midnight, as it is from the start and after
 *   `showDay` with today's date. Another day stays the one shown.
 * - A flow made with a fixed `day` (opened from Week) has no `dayBefore` or `dayAfter`, whichever day it is.
 *
 * Reading: Today opens each time the user comes back to it, so "Tidligere" is folded again also after another day.
 */
class TodayOtherDaysFlowTest {
    private var now: Now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())
    private val monday = day(-1)

    private val lunch = fixedTask("lunch", "Frokost", LocalTime(12, 0))
    private val dentist = fixedTask("dentist", "Tandlæge", LocalTime(16, 0))
    private val gym = openTask("gym", "Træning")
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val vacuum = openTask("vacuum", "Støvsuge")
    private val car = openTask("car", "Vaske bil")
    private val copy =
        copyWith(
            listOf(lunch, dentist, gym, medicine, vacuum, car),
            listOf(
                occurrenceOf(lunch),
                occurrenceOf(dentist),
                on(gym, monday),
                on(medicine, monday).copy(status = OccurrenceStatus.MISSED),
                on(vacuum, monday).copy(status = OccurrenceStatus.DONE),
                on(car, WEDNESDAY),
            ),
        )
    private lateinit var queue: FakeQueue

    private fun onToday(
        copy: ServerCopy = this.copy,
        day: LocalDate? = null,
        test: suspend TodayFlow.() -> Unit,
    ) = runBlocking<Unit> {
        queue = FakeQueue(copy) { now }
        val snoozes = StoredSnoozes(store, TimeZone.of("Europe/Copenhagen"))
        with(TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes, day)) {
            refresh()
            test()
        }
    }

    private fun TodayFlow.today(): Today = assertNotNull(state.value.today)

    private fun TodayFlow.row(task: TaskDto): TodayRow =
        with(today()) { (earlierNotMarked + withTime + anyTime + done).single { it.taskId == task.id } }

    private fun TodayFlow.notMarked() = today().earlierNotMarked.map { it.title }

    private fun TodayFlow.done() = today().done.map { it.title }

    // ---- Going there and back ----------------------------------------------------------

    @Test
    fun `AC-40 Today opens on today with an arrow to yesterday and one to tomorrow`() =
        onToday {
            assertEquals(TODAY to DayPlace.TODAY, today().day to today().place)
            assertEquals<Pair<LocalDate?, LocalDate?>>(monday to WEDNESDAY, today().dayBefore to today().dayAfter)
        }

    @Test
    fun `AC-40 an earlier day and a later day show their own tasks and today is one step back`() =
        onToday {
            showDay(monday)
            assertEquals(monday to DayPlace.EARLIER, today().day to today().place)
            assertEquals(listOf("Medicin", "Træning"), notMarked())
            assertEquals(listOf("Støvsuge"), done())

            showDay(WEDNESDAY)
            assertEquals(WEDNESDAY to DayPlace.LATER, today().day to today().place)
            assertEquals(listOf("Vaske bil"), today().anyTime.map { it.title })
            assertNotNull(today().calendar)

            showToday()
            assertEquals(TODAY to DayPlace.TODAY, today().day to today().place)
            assertEquals(listOf("Tandlæge"), today().withTime.map { it.title })
        }

    @Test
    fun `AC-40 the arrows go 7 days back and 14 days forward and no further`() =
        onToday {
            var back = 0
            while (back < 30) {
                showDay(today().dayBefore ?: break)
                back++
            }
            assertEquals(7 to day(-7), back to today().day)

            showToday()
            var forward = 0
            while (forward < 30) {
                showDay(today().dayAfter ?: break)
                forward++
            }
            assertEquals(14 to day(14), forward to today().day)
        }

    @Test
    fun `AC-40 with 0 days of late marking there is no arrow back from today`() =
        onToday(copy.copy(settings = copy.settings?.copy(lateMarkingDays = 0))) {
            assertNull(today().dayBefore)
            assertEquals(WEDNESDAY, today().dayAfter)
        }

    @Test
    fun `AC-40 starting again shows today`() {
        onToday { showDay(monday) }
        onToday { assertEquals(TODAY, today().day) }
    }

    @Test
    fun `AC-40 AC-30 a day opened from Week has no arrows also when it is today`() =
        listOf(TODAY, THURSDAY).forEach { opened ->
            onToday(day = opened) {
                assertEquals(opened, today().day)
                assertNull(today().dayBefore)
                assertNull(today().dayAfter)
            }
        }

    // ---- Midnight ----------------------------------------------------------------------

    private suspend fun TodayFlow.afterMidnight() {
        now = Now(WEDNESDAY, LocalTime(0, 1))
        refresh()
    }

    @Test
    fun `AC-40 today becomes the new day at midnight also after the user went away and came back`() {
        val ways =
            listOf<suspend TodayFlow.() -> Unit>(
                {},
                {
                    showDay(monday)
                    showToday()
                },
                {
                    showDay(monday)
                    showDay(assertNotNull(today().dayAfter))
                },
            )
        ways.forEach { way ->
            now = at(15, 0)
            onToday {
                way()
                afterMidnight()
                assertEquals(WEDNESDAY to DayPlace.TODAY, today().day to today().place)
                assertEquals(TODAY, today().dayBefore)
            }
        }
    }

    @Test
    fun `AC-40 another day stays the one shown at midnight and is seen from the new today`() {
        onToday {
            showDay(monday)
            afterMidnight()
            assertEquals(monday, today().day)
        }
        now = at(15, 0)
        onToday {
            showDay(WEDNESDAY)
            afterMidnight()
            assertEquals(WEDNESDAY to DayPlace.TODAY, today().day to today().place)
        }
    }

    // ---- Tidligere ---------------------------------------------------------------------

    @Test
    fun `AC-25a Tidligere is folded each time Today opens`() =
        onToday {
            assertEquals(listOf("Frokost"), notMarked())
            assertEquals(false, state.value.earlierOpen)

            toggleEarlier()
            assertEquals(true, state.value.earlierOpen)
            showDay(monday)
            showToday()
            assertEquals(false, state.value.earlierOpen)
        }

    @Test
    fun `AC-25a Tidligere is still open when the plan or the time changes`() =
        onToday {
            toggleEarlier()
            now = at(16, 29)
            refresh()
            assertEquals(listOf("Frokost"), notMarked())

            now = at(16, 30)
            refresh()
            assertEquals(listOf("Frokost", "Tandlæge"), notMarked())
            assertEquals(emptyList(), today().withTime)
            assertEquals(true, state.value.earlierOpen)
        }

    // ---- Ticks on an earlier day -------------------------------------------------------

    @Test
    fun `AC-39a AC-40 a task ticked on an earlier day keeps its place for its time and then goes to Done`() =
        onToday {
            showDay(monday)
            tick(row(medicine))
            assertEquals(listOf("Medicin", "Træning"), notMarked())
            assertEquals(listOf("Støvsuge"), done())

            tickGone(UndoOffer("action-1"))
            assertEquals(listOf("Træning"), notMarked())
            assertEquals(setOf("Medicin", "Støvsuge"), done().toSet())

            untick(row(medicine))
            assertEquals(listOf("Medicin", "Træning"), notMarked())
        }

    @Test
    fun `AC-39a AC-40 a done task's tick taken back puts it among those not marked on that day`() =
        onToday {
            showDay(monday)
            untick(row(vacuum))

            assertEquals(listOf<Action>(Action.UnmarkDone("action-1", vacuum.id, monday)), queue.enqueued)
            assertEquals(setOf("Medicin", "Støvsuge", "Træning"), notMarked().toSet())
            assertEquals(emptyList(), done())
            showToday()
            assertEquals(listOf("Frokost"), notMarked())
        }
}
