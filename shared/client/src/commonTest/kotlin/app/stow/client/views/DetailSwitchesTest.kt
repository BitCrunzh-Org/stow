package app.stow.client.views

import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.TodayFixtures.todayOf
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-27 part 2: each view shows only the details that are on (spec 003 AC-35; Views "Detail settings").
 * The screens draw a detail from the row model only while its switch is on, so the Today and Week view
 * models carry their view's switches, as `Next.details` already does for the Next view.
 *
 * API added in `app.stow.client.views` (names chosen here):
 * - `Today.details: TodayDetailsDto` (last parameter, default `TodayDetailsDto()`): the Today view's detail
 *   switches from `ViewPrefs.of(plan.viewSettings).today`, so the *Views* table defaults when nothing is synced.
 * - `Week.details: WeekDetailsDto` (last parameter, default `WeekDetailsDto()`): the Week view's switches from
 *   `ViewPrefs.of(plan.viewSettings).week`.
 *
 * The calendar's busy time already follows the Today "Busy time" switch (`TodayCalendars`); these tests pin
 * it, as nothing did before.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00, school 08:00 to 14:00.
 */
class DetailSwitchesTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0), title = "Tandlæge")
    private val laundry = openTask("laundry", title = "Vasketøj")

    // Today

    @Test
    fun `AC-35 the Today view uses the Views default details before anything is synced`() {
        val today = todayOf(shownToday(dentist, laundry))

        assertEquals(TodayDetailsDto(), today.details)
    }

    @Test
    fun `AC-35 the Today view uses the synced Today details`() {
        val synced = TodayDetailsDto(time = false, anchorIcon = false, energy = true, taskNote = true)
        val plan = shownToday(dentist, laundry, viewSettings = ViewSettingsDto(today = synced))

        assertEquals(synced, todayOf(plan).details)
    }

    @Test
    fun `AC-35 the Today view uses the Today details and not those of Next or Week`() {
        val settings = ViewSettingsDto(week = WeekDetailsDto(time = true, energy = true))
        val plan = shownToday(dentist, viewSettings = settings)

        assertEquals(TodayDetailsDto(), todayOf(plan).details)
    }

    @Test
    fun `AC-35 the calendar shows busy time while the Busy time detail is on as by default`() {
        val calendar = assertNotNull(todayOf(shownToday(dentist)).calendar)

        assertTrue(calendar.busy.isNotEmpty())
    }

    @Test
    fun `AC-35 the calendar leaves busy time out while the Busy time detail is off`() {
        val off = ViewSettingsDto(today = TodayDetailsDto(busyTime = false))
        val calendar = assertNotNull(todayOf(shownToday(dentist, viewSettings = off)).calendar)

        assertEquals(emptyList(), calendar.busy)
    }

    // Week

    @Test
    fun `AC-35 the Week view uses the Views default details before anything is synced`() {
        val week = WeekModel.of(shownToday(dentist, laundry), afternoon)

        assertEquals(WeekDetailsDto(), week.details)
    }

    @Test
    fun `AC-35 the Week view uses the synced Week details`() {
        val synced = WeekDetailsDto(time = true, anchorIcon = false, priorityMark = true)
        val plan = shownToday(dentist, laundry, viewSettings = ViewSettingsDto(week = synced))

        assertEquals(synced, WeekModel.of(plan, afternoon).details)
    }
}
