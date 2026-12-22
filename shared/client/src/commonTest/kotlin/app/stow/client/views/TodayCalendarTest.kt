package app.stow.client.views

import app.stow.api.OccurrenceOverridesDto
import app.stow.api.TimeRangeDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.ids
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shown
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.TodayFixtures.todayOf
import app.stow.domain.Now
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-12 Today logic, the calendar (spec 003 AC-26; Views "Today view" —
 * Calendar): a timeline of today's waking hours with busy time as blocks and
 * their rest time, fixed-time tasks at their time and tasks open for the day
 * in a strip at the top; the calendar can be turned off in settings.
 *
 * Intended API (names chosen here), next to [Today] in `app.stow.client.views`:
 * - `Today.calendarOn: Boolean` — the view settings' calendar switch
 *   (`ViewSettingsDto.calendarOn`, on by default and when there are none).
 * - `Today.calendar: TodayCalendar?` — null only when there are no plan
 *   settings (no waking hours to draw).
 * - `data class TodayCalendar(wakingStart: LocalTime, wakingEnd: LocalTime,
 *   busy: List<BusyItem>, fixed: List<TodayRow>, openStrip: List<TodayRow>)`
 *   — [fixed] holds every Planned fixed-time task today, the Now task too, in
 *   time order; [openStrip] the Planned open-for-the-day tasks today.
 * - `data class BusyItem(start: LocalTime, end: LocalTime, restUntil: LocalTime, title: String?)`
 *   — [restUntil] is [end] plus the block's rest after; [title] is null for a
 *   block without one (the screen shows "Optaget", AC-41).
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00,
 * school 08:00 to 14:00 with an hour's rest after.
 */
class TodayCalendarTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0), title = "Tandlæge", durationMinutes = 45)
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val laundry = openTask("laundry", title = "Vasketøj")

    private fun calendarOf(today: Today): TodayCalendar = assertNotNull(today.calendar)

    @Test
    fun `AC-26 offers the calendar by default`() {
        val today = todayOf(shownToday(dentist))

        assertTrue(today.calendarOn)
    }

    @Test
    fun `AC-26 does not offer the calendar when it is turned off in settings`() {
        val plan = shownToday(dentist, viewSettings = ViewSettingsDto(calendarOn = false))

        val today = todayOf(plan)

        assertFalse(today.calendarOn)
    }

    @Test
    fun `AC-26 spans the calendar over today's waking hours`() {
        val calendar = calendarOf(todayOf(shownToday(dentist)))

        assertEquals(LocalTime(8, 0), calendar.wakingStart)
        assertEquals(LocalTime(22, 0), calendar.wakingEnd)
    }

    @Test
    fun `AC-26 uses the waking hours of today's weekday`() {
        val base = StoreFixtures.settings()
        val tuesdayWaking = TimeRangeDto(LocalTime(6, 30), LocalTime(21, 0))
        val earlyTuesday = base.copy(wakingHours = base.wakingHours + (DayOfWeek.TUESDAY to tuesdayWaking))
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist)), settings = earlyTuesday)

        val calendar = calendarOf(todayOf(plan))

        assertEquals(LocalTime(6, 30), calendar.wakingStart)
        assertEquals(LocalTime(21, 0), calendar.wakingEnd)
    }

    @Test
    fun `AC-26 shows today's busy time as a block with its rest time after it`() {
        val calendar = calendarOf(todayOf(shownToday(dentist)))

        val school = calendar.busy.single()
        assertEquals(LocalTime(8, 0), school.start)
        assertEquals(LocalTime(14, 0), school.end)
        assertEquals(LocalTime(15, 0), school.restUntil)
    }

    @Test
    fun `AC-26 ends the rest of busy time without rest where the block ends`() {
        val base = StoreFixtures.settings()
        val noRest = base.copy(busy = base.busy.map { it.copy(restAfterMinutes = 0) })
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist)), settings = noRest)

        val school = calendarOf(todayOf(plan)).busy.single()

        assertEquals(LocalTime(14, 0), school.restUntil)
    }

    @Test
    fun `AC-26 shows no busy time on a day without it`() {
        val thursday = LocalDate(2026, 12, 17)
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist, date = thursday)))

        val calendar = calendarOf(todayOf(plan, now = Now(thursday, LocalTime(9, 0))))

        assertEquals(emptyList(), calendar.busy)
    }

    @Test
    fun `AC-26 shows no busy time on a day it is paused`() {
        val pausedMonday = LocalDate(2026, 12, 21)
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist, date = pausedMonday)))

        val calendar = calendarOf(todayOf(plan, now = Now(pausedMonday, LocalTime(9, 0))))

        assertEquals(emptyList(), calendar.busy)
    }

    @Test
    fun `AC-26 shows a busy block without a title as untitled`() {
        val school = calendarOf(todayOf(shownToday(dentist))).busy.single()

        assertNull(school.title)
    }

    @Test
    fun `AC-26 shows the busy block's title on the user's own phone also when it is private`() {
        val base = StoreFixtures.settings()
        val titled = base.copy(busy = base.busy.map { it.copy(title = "Skole", private = true) })
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist)), settings = titled)

        val school = calendarOf(todayOf(plan)).busy.single()

        assertEquals("Skole", school.title)
    }

    @Test
    fun `AC-26 places the fixed-time tasks at their time in time order`() {
        val plan = shownToday(medicine, dentist, laundry)

        val calendar = calendarOf(todayOf(plan))

        assertEquals(listOf(occurrenceId(dentist), occurrenceId(medicine)), ids(calendar.fixed))
        assertEquals(listOf(LocalTime(16, 0), LocalTime(20, 0)), calendar.fixed.map { it.time })
        assertEquals(listOf(45, 30), calendar.fixed.map { it.durationMinutes })
    }

    @Test
    fun `AC-26 keeps the task happening now on the timeline at its time`() {
        val plan = shownToday(medicine, dentist)

        val calendar = calendarOf(todayOf(plan, nowOccurrenceId = occurrenceId(dentist)))

        assertEquals(listOf(occurrenceId(dentist), occurrenceId(medicine)), ids(calendar.fixed))
    }

    @Test
    fun `AC-26 puts the tasks open for the day in the strip at the top and not on the timeline`() {
        val plan = shownToday(dentist, laundry)

        val calendar = calendarOf(todayOf(plan))

        assertEquals(listOf(occurrenceId(laundry)), ids(calendar.openStrip))
        assertTrue(calendar.fixed.none { it.occurrenceId == occurrenceId(laundry) })
    }

    @Test
    fun `AC-26 shows only today's tasks in the calendar`() {
        val tomorrow = LocalDate(2026, 12, 16)
        val plan =
            shown(
                listOf(dentist, laundry),
                listOf(occurrenceOf(dentist, date = tomorrow), occurrenceOf(laundry, date = tomorrow)),
            )

        val calendar = calendarOf(todayOf(plan))

        assertEquals(emptyList(), calendar.fixed)
        assertEquals(emptyList(), calendar.openStrip)
    }

    @Test
    fun `AC-48 sizes a fixed-time task in the calendar by the duration changed for this time`() {
        val changed = OccurrenceOverridesDto(title = "Tandlæge og røntgen", durationMinutes = 90)
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist, overrides = changed)))

        val item = calendarOf(todayOf(plan)).fixed.single()

        assertEquals(90, item.durationMinutes)
        assertEquals("Tandlæge og røntgen", item.title)
    }

    @Test
    fun `AC-48 shows the changed title in the open strip`() {
        val changed = OccurrenceOverridesDto(title = "Vask kun hvidt")
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, overrides = changed)))

        val item = calendarOf(todayOf(plan)).openStrip.single()

        assertEquals("Vask kun hvidt", item.title)
    }

    @Test
    fun `AC-26 has no calendar to draw before there are plan settings`() {
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist)), settings = null)

        val today = todayOf(plan)

        assertNull(today.calendar)
        assertEquals(listOf(occurrenceId(dentist)), ids(today.withTime))
    }

    @Test
    fun `AC-26 works out the calendar for the day in now and not for another day`() {
        // Wednesday also has school; Thursday has none.
        val thursday = LocalDate(2026, 12, 17)
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist, date = TODAY)))

        val calendar = calendarOf(todayOf(plan, now = Now(thursday, LocalTime(9, 0))))

        assertEquals(emptyList(), calendar.busy)
        assertEquals(emptyList(), calendar.fixed)
    }
}
