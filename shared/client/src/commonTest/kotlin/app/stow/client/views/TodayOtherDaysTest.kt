package app.stow.client.views

import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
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
import app.stow.client.views.WeekFixtures.WEDNESDAY
import app.stow.client.views.WeekFixtures.YESTERDAY
import app.stow.client.views.WeekFixtures.day
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-44 the days before and after today (spec 003 AC-40): where the arrows lead, and what an earlier and a later day
 * show. Which tasks of an earlier day are not marked is in [TodayEarlierNotMarkedTest].
 *
 * API (names chosen here), last in `Today`, each with a default:
 * - `dayBefore: LocalDate? = null` and `dayAfter: LocalDate? = null`: the days the arrows lead to, null without one.
 * - `place: DayPlace = DayPlace.TODAY`, with `enum class DayPlace { EARLIER, TODAY, LATER }`: where the day is, seen
 *   from today, for what the screen shows.
 *
 * Readings:
 * - "In time order" has the tasks without a time last.
 * - The list of an earlier day has the not marked tasks and Done alone, so its busy time is left out too.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00, late marking 3 days back and 14 days
 * planned ahead unless a test says otherwise.
 */
class TodayOtherDaysTest {
    private val walk = fixedTask("walk", LocalTime(9, 0))
    private val dentist = fixedTask("dentist", LocalTime(16, 0))
    private val pills = fixedTask("pills", LocalTime(20, 0), anchored = true)
    private val laundry = openTask("laundry")
    private val dishes = openTask("dishes")
    private val tasks = listOf(walk, dentist, pills, laundry, dishes)
    private val allOn = ViewSettingsDto(today = TodayDetailsDto(dayLoad = true, busyTime = true))

    private fun ShownPlan.on(day: LocalDate): Today = TodayModel.of(this, afternoon, null, day)

    private fun ShownPlan.arrows(day: LocalDate) = with(on(day)) { dayBefore to dayAfter }

    private fun planWith(
        lateMarkingDays: Int = 3,
        lookAheadDays: Int = 14,
    ): ShownPlan {
        val settings = StoreFixtures.settings()
        val changed = settings.copy(lateMarkingDays = lateMarkingDays, lookAheadDays = lookAheadDays)
        return shown(emptyList(), emptyList(), settings = changed)
    }

    // ---- The arrows --------------------------------------------------------------------

    @Test
    fun `AC-40 the arrows lead one day back and one day forward`() {
        val plan = planWith()

        listOf(-2, -1, 0, 1, 13).forEach {
            assertEquals<Pair<LocalDate?, LocalDate?>>(day(it - 1) to day(it + 1), plan.arrows(day(it)), "$it")
        }
    }

    @Test
    fun `AC-40 the arrow is gone at the last day in a direction`() {
        assertEquals<Pair<LocalDate?, LocalDate?>>(null to day(-2), planWith().arrows(day(-3)))
        assertEquals<Pair<LocalDate?, LocalDate?>>(day(13) to null, planWith().arrows(day(14)))
    }

    @Test
    fun `AC-40 with 0 days of late marking there is no arrow back from today`() {
        val plan = planWith(lateMarkingDays = 0)

        assertEquals<Pair<LocalDate?, LocalDate?>>(null to WEDNESDAY, plan.arrows(TODAY))
        assertEquals(TODAY, plan.on(WEDNESDAY).dayBefore)
    }

    @Test
    fun `AC-40 the arrow forward follows how far Stow plans ahead`() {
        assertEquals(WEDNESDAY, planWith(lookAheadDays = 1).on(TODAY).dayAfter)
        assertNull(planWith(lookAheadDays = 1).on(WEDNESDAY).dayAfter)
        assertNull(planWith(lookAheadDays = 0).on(TODAY).dayAfter)
    }

    @Test
    fun `AC-40 before there are plan settings the arrows go 7 days back and 14 forward`() {
        val plan = shown(emptyList(), emptyList(), settings = null)

        assertEquals<Pair<LocalDate?, LocalDate?>>(null to day(-6), plan.arrows(day(-7)))
        assertEquals<Pair<LocalDate?, LocalDate?>>(day(13) to null, plan.arrows(day(14)))
    }

    @Test
    fun `AC-40 a day says whether it is earlier than today or later`() {
        val places = listOf(-1, 0, 1).map { planWith().on(day(it)).place }

        assertEquals(listOf(DayPlace.EARLIER, DayPlace.TODAY, DayPlace.LATER), places)
    }

    // ---- An earlier day ----------------------------------------------------------------

    @Test
    fun `AC-40 an earlier day has those not marked in time order and then Done and nothing in today's groups`() {
        val occurrences =
            listOf(
                occurrenceOf(laundry, YESTERDAY),
                occurrenceOf(pills, YESTERDAY, OccurrenceStatus.MISSED),
                occurrenceOf(walk, YESTERDAY, notMoved = true),
                occurrenceOf(dentist, YESTERDAY, OccurrenceStatus.DONE),
                occurrenceOf(dishes),
            )

        val day = shown(tasks, occurrences).on(YESTERDAY)

        assertEquals(listOf(walk, pills, laundry).map { occurrenceId(it, YESTERDAY) }, ids(day.earlierNotMarked))
        assertEquals(listOf(occurrenceId(dentist, YESTERDAY)), ids(day.done))
        assertEquals(emptyList(), ids(day.withTime + day.anyTime))
        assertEquals(setOf(occurrenceId(dentist, YESTERDAY)), day.canUntick)
    }

    @Test
    fun `AC-40 a task Stow moved to another day shows on its new day only`() {
        val moved = occurrenceOf(laundry, WEDNESDAY).copy(repeatDate = YESTERDAY, moveCount = 1)
        val plan = shown(tasks, listOf(moved))

        assertEquals(emptyList(), ids(plan.on(YESTERDAY).earlierNotMarked))
        assertEquals(listOf(moved.id), ids(plan.on(WEDNESDAY).anyTime))
    }

    @Test
    fun `AC-40 an earlier day has no calendar no load no push and no busy time`() {
        // Yesterday was a Monday with school, and the laundry could still be moved.
        val occurrences = listOf(occurrenceOf(laundry, YESTERDAY), occurrenceOf(laundry, WEDNESDAY))
        val day = shown(tasks, occurrences, viewSettings = allOn).on(YESTERDAY)

        assertNull(day.calendar)
        assertNull(day.load)
        assertFalse(day.showPush)
        assertEquals(emptyList(), day.busy)
        assertEquals(allOn.today, day.details)
    }

    // ---- A later day -------------------------------------------------------------------

    @Test
    fun `AC-40 AC-30 a later day has the list the calendar and the load as a day opened from Week`() {
        val occurrences = listOf(walk, laundry).map { occurrenceOf(it, WEDNESDAY) }
        val day = shown(tasks, occurrences, viewSettings = allOn).on(WEDNESDAY)

        assertEquals(listOf(occurrenceId(walk, WEDNESDAY)), ids(day.withTime), "9:00 is not over on a later day")
        assertEquals(listOf(occurrenceId(laundry, WEDNESDAY)), ids(day.anyTime))
        assertEquals(emptyList(), ids(day.earlierNotMarked))
        assertEquals(listOf(occurrenceId(walk, WEDNESDAY)), ids(assertNotNull(day.calendar).fixed))
        assertNotNull(day.load)
        assertEquals(1, day.busy.size)
        assertFalse(day.showPush)
    }
}
