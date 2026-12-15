package app.stow.client.views

import app.stow.api.OccurrenceOverridesDto
import app.stow.api.toBusyBlocks
import app.stow.api.toDayLimits
import app.stow.api.toDomain
import app.stow.api.toUserSettings
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.dayLoadOn
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shown
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.TodayFixtures.todayOf
import app.stow.domain.OccurrenceStatus
import app.stow.planner.LoadLevel
import app.stow.planner.PlanInput
import app.stow.planner.Planner
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-12 Today logic, the day load and the push button (spec 003 AC-27, AC-28
 * visibility only; Views "Today view" — Load, Push the rest of today; Tasks
 * "Daily capacity and day load" — Load levels, "Push the rest of the day").
 *
 * Intended API (names chosen here), on [Today]:
 * - `load: LoadLevel?` — `Planner.dayLoad(…, now.date).level` on the shown
 *   plan when the Today view's Day load detail is on; null when it is off
 *   (the default) or there are no plan settings (no day limits).
 * - `showPush: Boolean` — true when at least one Planned task today can move
 *   (is not Anchored), the same set `Planner.previewPushRestOfDay` moves.
 *
 * Load levels: room left under 80 % of both limits, full from 80 % to 100 %,
 * over above either limit. Busy time counts its energy, not as a task.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00,
 * 8 energy points and 6 tasks a day, school today with 3 energy points.
 */
class TodayLoadAndPushTest {
    private val laundry = openTask("laundry", title = "Vasketøj", energy = 2)
    private val dishes = openTask("dishes", title = "Opvask", energy = 2)
    private val hoover = openTask("hoover", title = "Støvsug", energy = 2)
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val tomorrow = TODAY.plus(1, DateTimeUnit.DAY)

    // Load (AC-27)

    @Test
    fun `AC-27 shows no load bar while the Day load detail is off`() {
        val plan = shownToday(laundry, dishes)

        assertNull(todayOf(plan).load)
    }

    @Test
    fun `AC-27 shows room left when the day is under 80 percent of both limits`() {
        // School 3 + laundry 2 = 5 of 8 energy points, 1 of 6 tasks.
        val plan = shownToday(laundry, viewSettings = dayLoadOn)

        assertEquals(LoadLevel.ROOM_LEFT, todayOf(plan).load)
    }

    @Test
    fun `AC-27 shows full when the day reaches 80 percent of a limit`() {
        // School 3 + laundry 2 + dishes 2 = 7 of 8 energy points.
        val plan = shownToday(laundry, dishes, viewSettings = dayLoadOn)

        assertEquals(LoadLevel.FULL, todayOf(plan).load)
    }

    @Test
    fun `AC-27 shows over when the day goes above a limit`() {
        // School 3 + 3 tasks of 2 = 9 of 8 energy points.
        val plan = shownToday(laundry, dishes, hoover, viewSettings = dayLoadOn)

        assertEquals(LoadLevel.OVER, todayOf(plan).load)
    }

    @Test
    fun `AC-27 counts Anchored tasks in the load`() {
        // School 3 + laundry 2 + dishes 2 = 7 is full; an Anchored visit of 2 more makes 9, over.
        val visit = openTask("visit", title = "Besøg", energy = 2, anchored = true)
        val withoutVisit = shownToday(laundry, dishes, viewSettings = dayLoadOn)
        val withVisit = shownToday(laundry, dishes, visit, viewSettings = dayLoadOn)

        assertEquals(LoadLevel.FULL, todayOf(withoutVisit).load)
        assertEquals(LoadLevel.OVER, todayOf(withVisit).load)
    }

    @Test
    fun `AC-27 works the load out for today only`() {
        // Three tasks of 2 tomorrow would be over; today has only school and laundry.
        val plan =
            shown(
                listOf(laundry, dishes, hoover),
                listOf(
                    occurrenceOf(laundry),
                    occurrenceOf(dishes, date = tomorrow),
                    occurrenceOf(hoover, date = tomorrow),
                ),
                viewSettings = dayLoadOn,
            )

        assertEquals(LoadLevel.ROOM_LEFT, todayOf(plan).load)
    }

    @Test
    fun `AC-27 works the load out with Planner dayLoad on the local copy`() {
        val plan =
            shown(
                listOf(laundry, dishes, hoover, medicine),
                listOf(
                    occurrenceOf(laundry),
                    occurrenceOf(dishes, status = OccurrenceStatus.DONE),
                    occurrenceOf(hoover, status = OccurrenceStatus.WAITING),
                    occurrenceOf(medicine),
                ),
                viewSettings = dayLoadOn,
            )

        assertEquals(plannerLevel(plan), todayOf(plan).load)
    }

    @Test
    fun `AC-48 counts the energy changed for this one time in the load`() {
        // Series: school 3 + laundry 2 + dishes 2 = 7, full. This time laundry is 1: 6 of 8, room left.
        val lighter = OccurrenceOverridesDto(energy = 1)
        val plan =
            shown(
                listOf(laundry, dishes),
                listOf(occurrenceOf(laundry, overrides = lighter), occurrenceOf(dishes)),
                viewSettings = dayLoadOn,
            )

        assertEquals(LoadLevel.ROOM_LEFT, todayOf(plan).load)
    }

    @Test
    fun `AC-27 shows no load bar before there are plan settings`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry)), settings = null, viewSettings = dayLoadOn)

        assertNull(todayOf(plan).load)
    }

    // Push button visibility (AC-28)

    @Test
    fun `AC-28 shows the push button when a Planned task left today can move`() {
        val plan = shownToday(laundry, medicine)

        assertTrue(todayOf(plan).showPush)
    }

    @Test
    fun `AC-28 hides the push button when only Anchored tasks are left today`() {
        val plan =
            shown(
                listOf(laundry, medicine),
                listOf(occurrenceOf(laundry, status = OccurrenceStatus.DONE), occurrenceOf(medicine)),
            )

        assertFalse(todayOf(plan).showPush)
    }

    @Test
    fun `AC-28 hides the push button when every task today is done or skipped`() {
        val plan =
            shown(
                listOf(laundry, dishes),
                listOf(
                    occurrenceOf(laundry, status = OccurrenceStatus.DONE),
                    occurrenceOf(dishes, status = OccurrenceStatus.SKIPPED),
                ),
            )

        assertFalse(todayOf(plan).showPush)
    }

    @Test
    fun `AC-28 hides the push button on a day with no tasks`() {
        val plan = shown(emptyList(), emptyList())

        assertFalse(todayOf(plan).showPush)
    }

    @Test
    fun `AC-28 hides the push button when the movable tasks are on other days or waiting`() {
        val plan =
            shown(
                listOf(laundry, dishes, medicine),
                listOf(
                    occurrenceOf(laundry, date = tomorrow),
                    occurrenceOf(dishes, status = OccurrenceStatus.WAITING),
                    occurrenceOf(medicine),
                ),
            )

        assertFalse(todayOf(plan).showPush)
    }

    @Test
    fun `AC-28 shows the push button for a task with auto-move off as the push moves it too`() {
        val call = fixedTask("call", LocalTime(17, 0), title = "Ring til mor", autoMoveOff = true)
        val plan = shownToday(call, medicine)

        assertTrue(todayOf(plan).showPush)
    }

    @Test
    fun `AC-28 shows the push button for a fixed-time task whose time passed but is still Planned`() {
        val gym = fixedTask("gym", LocalTime(13, 0), title = "Træning")
        val plan = shownToday(gym, medicine)

        assertTrue(todayOf(plan).showPush)
    }

    @Test
    fun `AC-28 agrees with what the push preview would move`() {
        val plans =
            listOf(
                shownToday(laundry, medicine),
                shownToday(medicine),
                shown(listOf(laundry), listOf(occurrenceOf(laundry, status = OccurrenceStatus.DONE))),
            )

        plans.forEach { plan ->
            val wouldMove = Planner.previewPushRestOfDay(inputOf(plan)).moving.isNotEmpty()
            assertEquals(wouldMove, todayOf(plan).showPush)
        }
    }

    private fun inputOf(plan: ShownPlan): PlanInput {
        val settings = plan.settings ?: StoreFixtures.settings()
        val userSettings = settings.toUserSettings()
        return PlanInput(
            now = afternoon,
            tasks = plan.tasks.map { it.toDomain() },
            occurrences = plan.occurrences.map { it.toDomain() },
            limits = settings.toDayLimits(),
            waking = userSettings.wakingHours,
            busy = settings.toBusyBlocks(),
            settings = userSettings,
        )
    }

    private fun plannerLevel(plan: ShownPlan): LoadLevel = Planner.dayLoad(inputOf(plan), afternoon.date).level
}
