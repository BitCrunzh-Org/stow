package app.stow.planner

import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus

/** One time of a task that has ended and counts: [date] is the day it stood on when it ended. */
data class EndedOccurrence(
    val taskId: TaskId,
    val type: TaskType,
    val repeats: Boolean,
    val date: LocalDate,
    val done: Boolean,
    val moves: Int,
)

data class DoneOfPlanned(
    val done: Int,
    val planned: Int,
)

/** A repeating task, with how many times its counted occurrences moved. */
data class TaskCompletion(
    val taskId: TaskId,
    val count: DoneOfPlanned,
    val moves: Int,
)

/** The week from [monday] to Sunday, of which only the days in the period are counted. */
data class WeekCompletion(
    val monday: LocalDate,
    val count: DoneOfPlanned,
)

data class TypeCompletion(
    val type: TaskType,
    val count: DoneOfPlanned,
)

/**
 * Done out of planned in a period (spec 005 AC-26; *Tasks* "Completion statistics"). [tasks] has only those that
 * repeat, by id; [weeks] is oldest first and [types] in enum order. What had nothing end in the period has no row.
 */
data class CompletionStats(
    val overall: DoneOfPlanned,
    val tasks: List<TaskCompletion>,
    val weeks: List<WeekCompletion>,
    val types: List<TypeCompletion>,
) {
    companion object {
        /** Whether an occurrence with [status] counts as done or as not done; null when it is left out. */
        fun countsAsDone(status: OccurrenceStatus): Boolean? =
            when (status) {
                OccurrenceStatus.DONE -> true

                OccurrenceStatus.MISSED, OccurrenceStatus.CANCELLED, OccurrenceStatus.EXPIRED -> false

                OccurrenceStatus.SKIPPED, OccurrenceStatus.PLANNED, OccurrenceStatus.WAITING, OccurrenceStatus.MOVED,
                -> null
            }

        /** Counts those of [ended] that ended on one of [days]. */
        fun of(
            ended: List<EndedOccurrence>,
            days: ClosedRange<LocalDate>,
        ): CompletionStats {
            val counted = ended.filter { it.date in days }
            return CompletionStats(
                overall = countOf(counted),
                tasks =
                    counted
                        .filter { it.repeats }
                        .groupBy { it.taskId }
                        .map { (id, times) -> TaskCompletion(id, countOf(times), times.sumOf { it.moves }) }
                        .sortedBy { it.taskId.value },
                weeks =
                    counted
                        .groupBy { mondayOf(it.date) }
                        .map { (monday, times) -> WeekCompletion(monday, countOf(times)) }
                        .sortedBy { it.monday },
                types =
                    counted
                        .groupBy { it.type }
                        .map { (type, times) -> TypeCompletion(type, countOf(times)) }
                        .sortedBy { it.type },
            )
        }

        private fun countOf(times: List<EndedOccurrence>) = DoneOfPlanned(times.count { it.done }, times.size)

        private fun mondayOf(date: LocalDate) = date.minus(date.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
    }
}
