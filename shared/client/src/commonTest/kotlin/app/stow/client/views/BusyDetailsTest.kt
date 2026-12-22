package app.stow.client.views

import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.ids
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shown
import app.stow.client.views.TodayFixtures.todayOf
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-27a Detail switches that showed nothing (spec 003 AC-35 as updated for OQ-18 #121):
 * - Today "Busy time" in the list layout: each busy block is a row at its start time with its title, or
 *   "Optaget" if it has none; the row cannot be ticked or opened.
 * - Week "Busy time": each day row shows that day's busy blocks as time ranges only, without titles.
 * Each only while its own view's switch is on (Today on, Week off by default).
 *
 * Intended API (names chosen here), in `app.stow.client.views`:
 * - `Today.busy: List<BusyItem>` (last parameter, default `emptyList()`): the busy blocks on the shown day, in
 *   start order, while the Today "Busy time" switch is on; empty while it is off or without plan settings. Not
 *   tied to the calendar or the waking hours, so the list layout has them also with the calendar turned off.
 *   The title is kept also for a private block (this is the user's own phone, AC-41, AC-50). The busy blocks are
 *   no task rows: they are in none of the task groups and do not count in "Done (n)".
 * - `WeekDay.busy: List<BusyItem>` (last parameter, default `emptyList()`): the day's busy blocks in start
 *   order while the Week "Busy time" switch is on; empty while it is off. The screen leaves the titles out.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00, school Monday to Wednesday 08:00 to
 * 14:00 without a title, paused 21 December to 3 January. The Week shows Tuesday 15 to Monday 21 December.
 */
class BusyDetailsTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0), title = "Tandlæge")
    private val laundry = openTask("laundry", title = "Vasketøj")

    private val weekBusyOn = ViewSettingsDto(week = WeekDetailsDto(busyTime = true))
    private val todayBusyOff = ViewSettingsDto(today = TodayDetailsDto(busyTime = false))

    /** The fixture settings with [extra] busy blocks after school. */
    private fun settingsWith(vararg extra: BusyBlockDto): PlanSettingsDto {
        val base = StoreFixtures.settings()
        return base.copy(busy = base.busy + extra)
    }

    /** The fixture settings with school given [title] and [private]. */
    private fun schoolTitled(
        title: String,
        private: Boolean = false,
    ): PlanSettingsDto {
        val base = StoreFixtures.settings()
        return base.copy(busy = base.busy.map { it.copy(title = title, private = private) })
    }

    /** Football on Tuesdays 17:00 to 18:30, titled "Fodbold". */
    private val football =
        BusyBlockDto(
            days = listOf(DayOfWeek.TUESDAY),
            start = LocalTime(17, 0),
            end = LocalTime(18, 30),
            energy = 2,
            restAfterMinutes = 0,
            pauses = emptyList(),
            title = "Fodbold",
        )

    private fun planToday(
        settings: PlanSettingsDto? = StoreFixtures.settings(),
        viewSettings: ViewSettingsDto? = null,
    ): ShownPlan =
        shown(
            listOf(dentist, laundry),
            listOf(occurrenceOf(dentist), occurrenceOf(laundry)),
            settings = settings,
            viewSettings = viewSettings,
        )

    private fun weekOf(plan: ShownPlan): Week = WeekModel.of(plan, afternoon)

    private fun Week.on(date: LocalDate): WeekDay = days.single { it.date == date }

    // Today list: busy rows (Busy time on by default)

    @Test
    fun `AC-35 Today lists the day's busy block while Busy time is on as by default`() {
        val busy = todayOf(planToday()).busy

        val school = busy.single()
        assertEquals(LocalTime(8, 0), school.start)
        assertEquals(LocalTime(14, 0), school.end)
    }

    @Test
    fun `AC-35 Today lists a busy block without a title as untitled so the screen shows Optaget`() {
        val school = todayOf(planToday()).busy.single()

        assertEquals(null, school.title)
    }

    @Test
    fun `AC-35 Today lists a busy block with its title`() {
        val school = todayOf(planToday(schoolTitled("Skole"))).busy.single()

        assertEquals("Skole", school.title)
    }

    @Test
    fun `AC-35 Today lists a private busy block with its title on the user's own phone`() {
        val school = todayOf(planToday(schoolTitled("Terapi", private = true))).busy.single()

        assertEquals("Terapi", school.title)
    }

    @Test
    fun `AC-35 Today lists the day's busy blocks in start order`() {
        val busy = todayOf(planToday(settingsWith(football))).busy

        assertEquals(listOf(LocalTime(8, 0), LocalTime(17, 0)), busy.map { it.start })
        assertEquals(listOf(null, "Fodbold"), busy.map { it.title })
    }

    @Test
    fun `AC-35 Today lists no busy rows while Busy time is off`() {
        val today = todayOf(planToday(viewSettings = todayBusyOff))

        assertEquals(emptyList(), today.busy)
    }

    @Test
    fun `AC-35 Today lists busy rows also while the calendar is turned off`() {
        val noCalendar = ViewSettingsDto(calendarOn = false)

        val busy = todayOf(planToday(viewSettings = noCalendar)).busy

        assertEquals(listOf(LocalTime(8, 0)), busy.map { it.start })
    }

    @Test
    fun `AC-35 Today lists no busy rows before there are plan settings`() {
        val today = todayOf(planToday(settings = null))

        assertEquals(emptyList(), today.busy)
    }

    @Test
    fun `AC-35 Today lists no busy rows on a day without busy time`() {
        val thursday = LocalDate(2026, 12, 17)

        val today = TodayModel.of(planToday(), afternoon, null, day = thursday)

        assertEquals(emptyList(), today.busy)
    }

    @Test
    fun `AC-35 Today lists no busy rows on a day the busy time is paused`() {
        val pausedMonday = LocalDate(2026, 12, 21)

        val today = TodayModel.of(planToday(), afternoon, null, day = pausedMonday)

        assertEquals(emptyList(), today.busy)
    }

    @Test
    fun `AC-35 Today lists the busy blocks of the day it shows when opened from Week`() {
        val wednesday = LocalDate(2026, 12, 16)
        val onlyTuesday = settingsWith(football)

        val today = TodayModel.of(planToday(onlyTuesday), afternoon, null, day = wednesday)

        assertEquals(listOf(LocalTime(8, 0)), today.busy.map { it.start })
    }

    @Test
    fun `AC-35 busy rows are not task rows and do not count in the done count`() {
        val doneLaundry = occurrenceOf(laundry, status = OccurrenceStatus.DONE)
        val plan = shown(listOf(dentist, laundry), listOf(occurrenceOf(dentist), doneLaundry))

        val today = todayOf(plan)

        assertEquals(listOf(occurrenceId(dentist)), ids(today.atSetTimes))
        assertEquals(emptyList(), today.anyTime)
        assertEquals(listOf(occurrenceId(laundry)), ids(today.done))
        assertEquals(1, today.busy.size)
    }

    // Week: busy time ranges (Busy time off by default)

    @Test
    fun `AC-35 Week shows no busy time while Busy time is off as by default`() {
        val week = weekOf(planToday())

        assertTrue(week.days.all { it.busy.isEmpty() })
    }

    @Test
    fun `AC-35 Week shows each day's busy blocks while Busy time is on`() {
        val week = weekOf(planToday(viewSettings = weekBusyOn))

        val tuesday = week.on(TODAY).busy.single()
        assertEquals(LocalTime(8, 0), tuesday.start)
        assertEquals(LocalTime(14, 0), tuesday.end)
        assertEquals(listOf(LocalTime(8, 0)), week.on(LocalDate(2026, 12, 16)).busy.map { it.start })
    }

    @Test
    fun `AC-35 Week shows no busy time on a day without it or while it is paused`() {
        val week = weekOf(planToday(viewSettings = weekBusyOn))

        assertEquals(emptyList(), week.on(LocalDate(2026, 12, 17)).busy)
        assertEquals(emptyList(), week.on(LocalDate(2026, 12, 21)).busy)
    }

    @Test
    fun `AC-35 Week shows a day's busy blocks in start order`() {
        val week = weekOf(planToday(settingsWith(football), weekBusyOn))

        val ranges = week.on(TODAY).busy.map { it.start to it.end }
        assertEquals(listOf(LocalTime(8, 0) to LocalTime(14, 0), LocalTime(17, 0) to LocalTime(18, 30)), ranges)
    }

    @Test
    fun `AC-35 Week busy time follows the Week switch and not the Today one`() {
        val todayOnWeekOff = ViewSettingsDto(today = TodayDetailsDto(busyTime = true))
        val weekOnTodayOff =
            ViewSettingsDto(today = TodayDetailsDto(busyTime = false), week = WeekDetailsDto(busyTime = true))

        assertTrue(weekOf(planToday(viewSettings = todayOnWeekOff)).on(TODAY).busy.isEmpty())
        assertEquals(1, weekOf(planToday(viewSettings = weekOnTodayOff)).on(TODAY).busy.size)
    }

    @Test
    fun `AC-35 Week shows no busy time before there are plan settings`() {
        val week = weekOf(planToday(settings = null, viewSettings = weekBusyOn))

        assertTrue(week.days.all { it.busy.isEmpty() })
    }
}
