package app.stow.ui.today

import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.ServerCopy
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.Today
import app.stow.domain.Now
import app.stow.planner.LoadLevel
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-22 Today calendar and load in the state holder (spec 003 AC-26, AC-27), on the JVM over [FakeQueue]
 * (the real `LocalApply` over a server copy). Today is Tuesday 15 December 2026, 15:00 in Copenhagen; the
 * day limit is 6 energy points and 5 tasks; every task here costs 2 energy points.
 *
 * API (names chosen here), package `app.stow.ui.today`:
 * - `TodayState.calendarShown: Boolean = false` — the list/calendar switch; the list is the default.
 * - `TodayFlow.showCalendar(shown: Boolean)` — the switch: true shows the calendar, false the list.
 * - `TodayState.today.day` is the day shown (`Today.day`, see the client's `TodayDayTest`).
 *
 * Reading chosen: the switch is kept by the state holder while the app runs; it is not saved.
 */
class TodayCalendarFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private var now: Now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())

    private val dentist = fixedTask("dentist", "Tandlæge", LocalTime(16, 0))
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val laundry = openTask("laundry", "Vasketøj")
    private val dishes = openTask("dishes", "Opvask")

    private val dayLoadOn = ViewSettingsDto(today = TodayDetailsDto(dayLoad = true))

    private lateinit var queue: FakeQueue

    private fun flowOver(copy: ServerCopy): TodayFlow {
        queue = FakeQueue(copy) { now }
        return TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
    }

    private fun TodayFlow.today(): Today = assertNotNull(state.value.today)

    @Test
    fun `AC-26 the Today view opens on the list`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist, laundry))
            flow.refresh()

            assertEquals(false, flow.state.value.calendarShown)
        }

    @Test
    fun `AC-26 the switch at the top changes to the calendar and back to the list`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist, laundry))
            flow.refresh()

            flow.showCalendar(true)
            assertEquals(true, flow.state.value.calendarShown)

            flow.showCalendar(false)
            assertEquals(false, flow.state.value.calendarShown)
        }

    @Test
    fun `AC-26 the calendar stays shown when the plan changes`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist, laundry))
            flow.refresh()
            flow.showCalendar(true)

            flow.tick(assertNotNull(flow.today().calendar).openStrip.single())

            assertEquals(true, flow.state.value.calendarShown)
        }

    @Test
    fun `AC-26 the Today view shows today so a tapped slot adds on today`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist, laundry))
            flow.refresh()

            assertEquals(TODAY, flow.today().day)
        }

    @Test
    fun `AC-26 the calendar holds today's fixed-time tasks and the open strip`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist, medicine, laundry))
            flow.refresh()

            val calendar = assertNotNull(flow.today().calendar)
            assertEquals(listOf("Tandlæge", "Medicin"), calendar.fixed.map { it.title })
            assertEquals(listOf("Vasketøj"), calendar.openStrip.map { it.title })
        }

    @Test
    fun `AC-27 there is no load bar while the Day load detail is off`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist, laundry))
            flow.refresh()

            assertNull(flow.today().load)
        }

    @Test
    fun `AC-27 with Day load on the bar shows the load of the local copy and follows a tick at once`() =
        runBlocking {
            // 4 tasks of 2 points: 8 of 6 points is over; after one is done, 6 of 6 is full.
            val flow = flowOver(copyOf(dentist, medicine, laundry, dishes).copy(viewSettings = dayLoadOn))
            flow.refresh()
            assertEquals(LoadLevel.OVER, flow.today().load)

            flow.tick(assertNotNull(flow.today().calendar).openStrip.first())

            assertEquals(LoadLevel.FULL, flow.today().load)
        }

    @Test
    fun `AC-27 a light day shows room left`() =
        runBlocking {
            val flow = flowOver(copyOf(laundry).copy(viewSettings = dayLoadOn))
            flow.refresh()

            assertEquals(LoadLevel.ROOM_LEFT, flow.today().load)
        }
}
