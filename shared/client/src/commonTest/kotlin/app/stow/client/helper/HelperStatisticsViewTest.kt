package app.stow.client.helper

import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperEndedDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.domain.Now
import app.stow.domain.TaskType
import app.stow.planner.DoneOfPlanned
import app.stow.planner.StatsPeriod
import app.stow.planner.TypeCompletion
import app.stow.planner.WeekCompletion
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Slice 005 T-18, first part (AC-26, AC-20): the numbers of the Statistics area, worked out from [HelperPlan] and a
 * chosen period. What counts, and the ends of periods and weeks, are in `CompletionStatsTest`. Today is Monday
 * 14 December 2026.
 *
 * API chosen here, in `app.stow.client.helper`:
 * - `HelperStatisticsView.statistics(plan: HelperPlan, now: Now, period: StatsPeriod): HelperStatistics?`, null when
 *   the helper may not see statistics
 * - `HelperStatistics(days: ClosedRange<LocalDate>, overall: DoneOfPlanned, repeating: List<HelperTaskStatistics>,
 *   weeks: List<WeekCompletion>, types: List<TypeCompletion>)`; `days` is the period as dates, for its heading
 * - `HelperTaskStatistics(task: HelperTaskDto, count: DoneOfPlanned, moves: Int)`
 *
 * Readings:
 * - The type of a task, and whether it repeats, are what they are now, also for times that ended before a change.
 * - A row has the title of the series, not one changed for a single time. Rows are in title order, then by id.
 * - A time whose task is not in the plan is left out.
 */
class HelperStatisticsViewTest {
    private val now = Now(TODAY, LocalTime(12, 0))

    private fun daily(
        id: String,
        title: String = "Title $id",
        type: TaskType = TaskType.HOUSEHOLD,
    ) = task(id).copy(title = title, type = type, repeat = RepeatRuleDto.Daily)

    private fun ended(
        task: HelperTaskDto,
        daysAgo: Int = 0,
        done: Boolean = true,
        moves: Int = 0,
    ) = HelperEndedDto(task.id, TODAY.minus(daysAgo, DateTimeUnit.DAY), done, moves)

    private fun planWith(
        tasks: List<HelperTaskDto>,
        vararg ended: HelperEndedDto,
    ) = plan(tasks).copy(statistics = ended.toList())

    private fun HelperPlan.over(
        period: StatsPeriod,
        at: Now = now,
    ) = assertNotNull(HelperStatisticsView.statistics(this, at, period))

    @Test
    fun `AC-26 each repeating task has a row with done of planned and its moves in title order`() {
        val teeth = daily("1", title = "Teeth")
        val laundry = daily("2", title = "Laundry")
        val sameTitle = daily("0", title = "Teeth")

        val shown =
            planWith(
                listOf(teeth, laundry, sameTitle),
                ended(teeth),
                ended(teeth, daysAgo = 1, done = false),
                ended(laundry, moves = 2),
                ended(sameTitle),
            ).over(StatsPeriod.Last7Days)

        val expected =
            listOf(
                HelperTaskStatistics(laundry, DoneOfPlanned(1, 1), moves = 2),
                HelperTaskStatistics(sameTitle, DoneOfPlanned(1, 1), moves = 0),
                HelperTaskStatistics(teeth, DoneOfPlanned(1, 2), moves = 0),
            )
        assertEquals(expected, shown.repeating)
    }

    @Test
    fun `AC-26 the overall numbers are per week and type and count single tasks too`() {
        val teeth = daily("teeth", type = TaskType.DAILY_CARE)
        val bank = task("bank").copy(type = TaskType.OTHER)

        val yesterday = listOf(ended(teeth, daysAgo = 1), ended(bank, daysAgo = 1, done = false))

        val shown =
            planWith(listOf(teeth, bank), ended(teeth), *yesterday.toTypedArray()).over(StatsPeriod.Last7Days)

        assertEquals(DoneOfPlanned(2, 3), shown.overall)
        val lastWeek = LocalDate(2026, 12, 7)
        assertEquals(
            listOf(WeekCompletion(lastWeek, DoneOfPlanned(1, 2)), WeekCompletion(TODAY, DoneOfPlanned(1, 1))),
            shown.weeks,
        )
        assertEquals(
            setOf(
                TypeCompletion(TaskType.DAILY_CARE, DoneOfPlanned(2, 2)),
                TypeCompletion(TaskType.OTHER, DoneOfPlanned(0, 1)),
            ),
            shown.types.toSet(),
        )
        assertEquals(listOf("teeth"), shown.repeating.map { it.task.id })
    }

    @Test
    fun `AC-26 the same plan answers for the last 7 days and the last 30 days and chosen dates`() {
        val walk = daily("walk")
        val plan = planWith(listOf(walk), *listOf(0, 6, 7, 29, 30, 200).map { ended(walk, it) }.toTypedArray())
        val chosen = StatsPeriod.Chosen(LocalDate(2026, 1, 1), LocalDate(2026, 11, 30))

        val shown = listOf(StatsPeriod.Last7Days, StatsPeriod.Last30Days, chosen).map { plan.over(it) }

        assertEquals(listOf(2, 4, 3), shown.map { it.overall.planned })
        assertEquals(
            listOf(LocalDate(2026, 12, 8)..TODAY, LocalDate(2026, 11, 15)..TODAY, chosen.from..chosen.to),
            shown.map { it.days },
        )
    }

    @Test
    fun `AC-26 the last 7 days follow the day it is now when the plan is from the day before`() {
        val walk = daily("walk")
        val tomorrow = Now(TODAY.plus(1, DateTimeUnit.DAY), LocalTime(0, 5))

        val shown = planWith(listOf(walk), ended(walk, daysAgo = 6)).over(StatsPeriod.Last7Days, tomorrow)

        assertEquals(0, shown.overall.planned)
    }

    @Test
    fun `AC-26 a time whose task is not in the plan is left out`() {
        val walk = daily("walk")

        val shown = planWith(listOf(walk), ended(walk), ended(daily("gone"))).over(StatsPeriod.Last7Days)

        assertEquals(DoneOfPlanned(1, 1), shown.overall)
        assertEquals(listOf("walk"), shown.repeating.map { it.task.id })
    }

    @Test
    fun `AC-20 without the permission there are no statistics which is not the same as nothing ended yet`() {
        val walk = daily("walk")
        val without = plan(listOf(walk)).copy(statistics = null)

        assertNull(HelperStatisticsView.statistics(without, now, StatsPeriod.Last7Days))

        val nothingYet = planWith(listOf(walk)).over(StatsPeriod.Last7Days)
        assertEquals(DoneOfPlanned(0, 0), nothingYet.overall)
        assertEquals(emptyList(), nothingYet.repeating)
        assertEquals(emptyList(), nothingYet.weeks)
        assertEquals(emptyList(), nothingYet.types)
    }
}
