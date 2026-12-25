package app.stow.client.views

import app.stow.api.BeforeDoneDto
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.ids
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.WeekFixtures.THURSDAY
import app.stow.client.views.WeekFixtures.WEDNESDAY
import app.stow.client.views.WeekFixtures.YESTERDAY
import app.stow.client.views.WeekFixtures.daysAgo
import app.stow.client.views.WeekFixtures.plan
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-43 (AC-39a, with AC-25, AC-29a, AC-30 and AC-40): where a done task shows while its tick can still be
 * taken back on its card, and which tasks in Done can have their mark taken back. Today is Tuesday 15 December 2026,
 * 15:00, with late marking 3 days back.
 *
 * API (names chosen here):
 * - `TodayModel.of(…, ticked: Set<String> = emptySet())` and `WeekModel.of(plan, now, ticked = emptySet())`, last: the
 *   occurrence ids of the tasks just ticked on their cards. One of them that is Done is where it was before its mark.
 * - `Today.canUntick: Set<String> = emptySet()`, last: the occurrence ids in [Today.done] that `UnmarkDone` can still
 *   be sent for, by the same limit as `LocalApply`.
 *
 * Reading: only the rows follow [ticked]. The count, the load and Next may follow the plan at once.
 */
class TickedTasksTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0))
    private val medicine = fixedTask("medicine", LocalTime(20, 0))
    private val first = openTask("first", priority = Priority.HIGH)
    private val second = openTask("second")
    private val third = openTask("third", priority = Priority.LOW)
    private val tasks = listOf(dentist, medicine, first, second, third)

    /** [task] marked done, from [before]. */
    private fun done(
        task: TaskDto,
        date: LocalDate = TODAY,
        before: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): OccurrenceDto = occurrenceOf(task, date, OccurrenceStatus.DONE).copy(beforeDone = BeforeDoneDto(before))

    private fun today(
        plan: ShownPlan,
        vararg ticked: TaskDto,
        date: LocalDate = TODAY,
        day: LocalDate = TODAY,
    ) = TodayModel.of(plan, afternoon, null, day, ticked.map { occurrenceId(it, date) }.toSet())

    @Test
    fun `AC-39a a task just ticked is still at its place in its group and not in Done`() {
        val occurrences = listOf(done(dentist), occurrenceOf(medicine), occurrenceOf(first), done(second), done(third))
        val today = today(plan(tasks, occurrences), dentist, second)

        assertEquals(listOf(dentist, medicine).map { occurrenceId(it) }, ids(today.withTime))
        assertEquals(listOf(first, second).map { occurrenceId(it) }, ids(today.anyTime))
        assertEquals(listOf(occurrenceId(third)), ids(today.done))
    }

    @Test
    fun `AC-39a AC-40 a task just ticked on an earlier day is still among those not marked`() {
        val occurrences =
            listOf(done(first, YESTERDAY), done(second, YESTERDAY, OccurrenceStatus.MISSED), done(third, YESTERDAY))
        val today = today(plan(tasks, occurrences), first, second, date = YESTERDAY, day = YESTERDAY)

        assertEquals(listOf(first, second).map { occurrenceId(it, YESTERDAY) }, ids(today.earlierNotMarked))
        assertEquals(listOf(occurrenceId(third, YESTERDAY)), ids(today.done))
    }

    @Test
    fun `AC-39a AC-25a a task of Tidligere just ticked is still there and not in Done`() {
        val run = fixedTask("run", LocalTime(9, 0))
        val swim = fixedTask("swim", LocalTime(10, 0))
        val plan = plan(tasks + run + swim, listOf(done(run), done(swim)))

        val today = today(plan, run)
        assertEquals(listOf(occurrenceId(run)), ids(today.earlierNotMarked))
        assertEquals(listOf(occurrenceId(swim)), ids(today.done))
    }

    @Test
    fun `AC-39a a task just ticked follows the plan when it has another day or is gone`() {
        val moved = done(second).copy(date = WEDNESDAY)
        assertEquals(emptyList(), ids(today(plan(tasks, listOf(moved)), second).anyTime))
        assertEquals(emptyList(), ids(today(plan(tasks, emptyList()), second).anyTime))

        val skipped = occurrenceOf(second, status = OccurrenceStatus.SKIPPED)
        assertEquals(emptyList(), ids(today(plan(tasks, listOf(skipped)), second).anyTime))
    }

    @Test
    fun `AC-30 AC-39a a task just ticked in Week is still at its place on its day`() {
        val occurrences = listOf(first, second, third).map { done(it, THURSDAY) } + occurrenceOf(medicine, THURSDAY)
        val plan = plan(tasks, occurrences)

        fun rows(vararg ticked: TaskDto): List<String> {
            val week = WeekModel.of(plan, afternoon, ticked.map { occurrenceId(it, THURSDAY) }.toSet())
            return ids(week.days.single { it.date == THURSDAY }.rows)
        }
        assertEquals(listOf(medicine, first, third).map { occurrenceId(it, THURSDAY) }, rows(first, third))
        assertEquals(listOf(occurrenceId(medicine, THURSDAY)), rows())
    }

    @Test
    fun `AC-39a the mark of a task in Done can be taken back as long back as one can be marked late`() {
        fun canUntick(daysAgo: Int): Boolean {
            val day = daysAgo(daysAgo)
            val shown = today(plan(tasks, listOf(done(second, day))), day = day)
            assertEquals(listOf(occurrenceId(second, day)), ids(shown.done))
            return occurrenceId(second, day) in shown.canUntick
        }
        assertEquals(mapOf(0 to true, 3 to true, 4 to false), listOf(0, 3, 4).associateWith { canUntick(it) })
    }

    @Test
    fun `AC-39a one marked done on the waiting list has no day to be too late for`() {
        val day = daysAgo(4)
        val shown = today(plan(tasks, listOf(done(second, day, OccurrenceStatus.WAITING))), day = day)
        assertEquals(setOf(occurrenceId(second, day)), shown.canUntick)
    }

    @Test
    fun `AC-39a only a task in Done has a mark to take back`() {
        val skipped = occurrenceOf(first, status = OccurrenceStatus.SKIPPED)
        val today = today(plan(tasks, listOf(skipped, done(second), occurrenceOf(third), done(dentist))), dentist)
        assertEquals(setOf(occurrenceId(second)), today.canUntick)
    }
}
