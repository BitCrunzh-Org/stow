package app.stow.client.views

import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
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
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-44 "Tidligere" on today (spec 003 AC-25a, with AC-22, AC-25, AC-26 and AC-28): today's own tasks that are not
 * marked and whose time is over. That it is folded is in the tests of `shared/ui`.
 *
 * API: on today `Today.earlierNotMarked` holds them in time order, and they are then not in `Today.withTime`.
 *
 * Readings:
 * - A task comes there at the minute its duration ends: until then it is happening now.
 * - A task that runs past midnight is not over while the day lasts.
 * - "Not marked" is as in AC-40, so an Anchored task that became Missed when today's waking hours ended is still here
 *   for the rest of the day.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026.
 */
class TodayTidligereTest {
    private val gym = fixedTask("gym", LocalTime(14, 0), durationMinutes = 45)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ) = Now(TODAY, LocalTime(hour, minute))

    /** Whether the only task of [plan] is in Tidligere at [now]; it is in Nu og senere if not, and never in both. */
    private fun isOver(
        plan: ShownPlan,
        now: Now,
    ): Boolean {
        val today = todayOf(plan, now)
        assertEquals(1, today.earlierNotMarked.size + today.withTime.size, "at ${now.time}")
        return today.earlierNotMarked.isNotEmpty()
    }

    private fun planOf(
        task: TaskDto,
        change: OccurrenceDto.() -> OccurrenceDto,
    ) = shown(listOf(task), listOf(occurrenceOf(task).change()))

    @Test
    fun `AC-25a a task comes to Tidligere when its time and its duration have passed`() {
        val plan = shownToday(gym)
        val times = listOf(at(13, 59), at(14, 0), at(14, 44), at(14, 45), at(21, 0))

        assertEquals(listOf(false, false, false, true, true), times.map { isOver(plan, it) })
    }

    @Test
    fun `AC-25a the postponed time counts instead of the time while the reminder is postponed`() {
        val plan = planOf(gym) { copy(postponedTo = LocalTime(16, 0)) }

        assertEquals(listOf(false, false, true), listOf(at(15), at(16, 44), at(16, 45)).map { isOver(plan, it) })
    }

    @Test
    fun `AC-25a AC-48 the duration changed for this one time counts`() {
        val plan = planOf(gym) { copy(overrides = OccurrenceOverridesDto(durationMinutes = 90)) }

        assertEquals(listOf(false, true), listOf(at(15, 29), at(15, 30)).map { isOver(plan, it) })
    }

    @Test
    fun `AC-25a a task that runs past midnight is not over today`() {
        val late = fixedTask("late", LocalTime(23, 30), durationMinutes = 60)

        assertEquals(listOf(false, false), listOf(at(8), at(23, 59)).map { isOver(shownToday(late), it) })
    }

    @Test
    fun `AC-25a Tidligere is in time order and the rest of the day stays in its groups`() {
        val walk = fixedTask("walk", LocalTime(9, 0))
        val medicine = fixedTask("medicine", LocalTime(8, 0), anchored = true)
        val dentist = fixedTask("dentist", LocalTime(16, 0))
        val laundry = openTask("laundry")

        val today = todayOf(shownToday(gym, dentist, walk, laundry, medicine))

        assertEquals(listOf(medicine, walk, gym).map { occurrenceId(it) }, ids(today.earlierNotMarked))
        assertEquals(listOf(occurrenceId(dentist)), ids(today.withTime))
        assertEquals(listOf(occurrenceId(laundry)), ids(today.anyTime))
    }

    @Test
    fun `AC-25a a task without a time stays in Any time today all day`() {
        val today = todayOf(shownToday(openTask("laundry")), at(23, 59))

        assertEquals(emptyList(), ids(today.earlierNotMarked))
        assertEquals(1, today.anyTime.size)
    }

    @Test
    fun `AC-25a a Not moved task and one Missed today are in Tidligere`() {
        val medicine = fixedTask("medicine", LocalTime(20, 0), anchored = true)
        val occurrences =
            listOf(occurrenceOf(gym, notMoved = true), occurrenceOf(medicine, status = OccurrenceStatus.MISSED))

        val today = todayOf(shown(listOf(gym, medicine), occurrences), at(22, 30))

        assertEquals(listOf(gym, medicine).map { occurrenceId(it) }, ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-25a a task that was marked or has no place today is not in Tidligere`() {
        val others = OccurrenceStatus.entries - OccurrenceStatus.PLANNED - OccurrenceStatus.MISSED

        others.forEach { status ->
            val plan = planOf(gym) { copy(status = status) }
            assertEquals(emptyList(), ids(todayOf(plan, at(21)).earlierNotMarked), "$status")
        }
    }

    @Test
    fun `AC-25a a task that got a later time today leaves Tidligere`() {
        assertEquals(true, isOver(shownToday(gym), at(15)))
        assertEquals(false, isOver(planOf(gym) { copy(time = LocalTime(18, 0)) }, at(15)))
    }

    // ---- What does not change ----------------------------------------------------------

    @Test
    fun `AC-22 AC-25a a task in Tidligere is still Next while its grace period lasts`() {
        // The gym takes 45 minutes and the grace period is 30, so until 15:15.
        val plan = shownToday(gym, openTask("laundry"))
        assertEquals(1, todayOf(plan, at(14, 50)).earlierNotMarked.size)

        assertEquals(gym.id, NextTask.of(plan, at(14, 50)).task?.taskId)
        assertEquals(gym.id, NextTask.of(plan, at(15, 15)).task?.taskId)
        assertEquals("task-laundry", NextTask.of(plan, at(15, 16)).task?.taskId)
    }

    @Test
    fun `AC-26 AC-25a a task in Tidligere is still at its time on the calendar`() {
        val dentist = fixedTask("dentist", LocalTime(16, 0))
        val calendar = assertNotNull(todayOf(shownToday(dentist, gym)).calendar)

        assertEquals(listOf(gym, dentist).map { occurrenceId(it) }, ids(calendar.fixed))
    }

    @Test
    fun `AC-28 AC-25a a task in Tidligere that can move still has the push`() {
        assertTrue(todayOf(shownToday(gym)).showPush)
    }
}
