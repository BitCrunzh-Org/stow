package app.stow.client.helper

import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.domain.Now
import app.stow.domain.TaskId
import app.stow.planner.CompletionStats
import app.stow.planner.DoneOfPlanned
import app.stow.planner.EndedOccurrence
import app.stow.planner.StatsPeriod
import app.stow.planner.TypeCompletion
import app.stow.planner.WeekCompletion
import kotlinx.datetime.LocalDate

/**
 * What the Statistics area shows for [days] (slice 005 AC-26): [overall] with its split per week and type counts
 * single tasks too, and [repeating] has a row per series in title order.
 */
data class HelperStatistics(
    val days: ClosedRange<LocalDate>,
    val overall: DoneOfPlanned,
    val repeating: List<HelperTaskStatistics>,
    val weeks: List<WeekCompletion>,
    val types: List<TypeCompletion>,
)

/** A repeating task, with how many times it moved. */
data class HelperTaskStatistics(
    val task: HelperTaskDto,
    val count: DoneOfPlanned,
    val moves: Int,
)

/** The Statistics area's logic (slice 005 AC-26): pure, from the helper's plan alone. */
object HelperStatisticsView {
    /**
     * The numbers of [plan] for [period], where `now` is the user's local date and time. Null when the helper may
     * not see statistics (AC-20).
     */
    fun statistics(
        plan: HelperPlan,
        now: Now,
        period: StatsPeriod,
    ): HelperStatistics? {
        val tasksById = plan.tasks.associateBy { it.id }
        val ended =
            plan.statistics?.mapNotNull { time ->
                tasksById[time.taskId]?.let { task ->
                    EndedOccurrence(
                        taskId = TaskId(task.id),
                        type = task.type,
                        repeats = task.repeat != RepeatRuleDto.None,
                        date = time.date,
                        done = time.done,
                        moves = time.moves,
                    )
                }
            } ?: return null
        val days = period.days(now.date)
        val stats = CompletionStats.of(ended, days)
        return HelperStatistics(
            days = days,
            overall = stats.overall,
            repeating =
                stats.tasks
                    .map { HelperTaskStatistics(tasksById.getValue(it.taskId.value), it.count, it.moves) }
                    .sortedWith(inTitleOrder),
            weeks = stats.weeks,
            types = stats.types,
        )
    }

    private val inTitleOrder: Comparator<HelperTaskStatistics> =
        compareBy<HelperTaskStatistics, String>(String.CASE_INSENSITIVE_ORDER) { it.task.title }.thenBy { it.task.id }
}
