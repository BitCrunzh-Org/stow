package app.stow.ui.today

import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.Today
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.on
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-23 a day tapped in the Week view opens in the Today layout (spec 003 AC-30). Today is Tuesday
 * 15 December 2026, 15:00 in Copenhagen; laundry is today, the car wash (open for the day) and the
 * doctor at 10:00 are on Thursday.
 *
 * API (named here): `TodayFlow` gains a last parameter `day: LocalDate? = null`: null follows today (as
 * before); a date shows that day through `TodayModel.of(plan, now, nowOccurrenceId, day = date)`.
 */
class TodayFlowDayTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val now: Now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())

    private val laundry = openTask("laundry", "Vasketøj")
    private val car = openTask("car", "Vaske bil").copy(date = THURSDAY)
    private val doctor = fixedTask("doctor", "Læge", LocalTime(10, 0)).copy(date = THURSDAY)

    private fun dayFlow(day: LocalDate?): TodayFlow {
        val occurrences = listOf(occurrenceOf(laundry), on(car, THURSDAY), on(doctor, THURSDAY))
        val queue = FakeQueue(copyWith(listOf(laundry, car, doctor), occurrences)) { now }
        return TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone), day = day)
    }

    private fun TodayFlow.today(): Today = assertNotNull(state.value.today)

    @Test
    fun `AC-30 a day opened from the week shows that day's tasks in the Today layout`() =
        runBlocking {
            val flow = dayFlow(THURSDAY)
            flow.refresh()

            val day = flow.today()
            assertEquals(THURSDAY, day.day)
            assertNull(day.now)
            assertEquals(listOf("Læge"), day.atSetTimes.map { it.title })
            assertEquals(listOf("Vaske bil"), day.anyTime.map { it.title })
        }

    @Test
    fun `AC-30 a day opened from the week offers no push of the rest of today`() =
        runBlocking {
            val flow = dayFlow(THURSDAY)
            flow.refresh()

            assertFalse(flow.today().showPush)
        }

    @Test
    fun `AC-30 without a day the Today flow still shows today`() =
        runBlocking {
            val flow = dayFlow(null)
            flow.refresh()

            val today = flow.today()
            assertEquals(TODAY, today.day)
            assertEquals(listOf("Vasketøj"), (listOfNotNull(today.now) + today.anyTime).map { it.title })
        }
}
