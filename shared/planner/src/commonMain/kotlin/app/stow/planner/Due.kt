// Named Due.kt as in plan.md: it holds the due check and its result.
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename")

package app.stow.planner

import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil

/**
 * What is due at `now` (AC-11 to AC-14).
 *
 * [occurrences] holds every input occurrence in the same order, with the same
 * dates and times: Anchored ones whose day ended undone are Missed, and ones
 * with auto-move off whose slot or day has passed are marked "Not moved".
 * [toReplan] holds the occurrences due for re-planning, exactly as in the input.
 */
internal data class DueCheck(
    val occurrences: List<Occurrence>,
    val toReplan: List<Occurrence>,
)

private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR

private val LocalTime.minuteOfDay: Int get() = hour * MINUTES_PER_HOUR + minute

/**
 * Checks every Planned occurrence against `now` (AC-11 to AC-14). Other
 * statuses are left as they are. Nothing is moved here.
 *
 * - Anchored: never due. Becomes Missed once its day has ended (AC-13).
 * - Movable fixed-time: passed once its time, or its last postponed time, plus
 *   the grace period has passed (AC-11).
 * - Movable open for the day: passed once its day's waking hours have ended (AC-12).
 * - Neither has passed during the grace period after its mark as done was taken
 *   back (spec 003 AC-39a, see [takenBackJustNow]).
 * - A passed movable occurrence is due, unless auto-move is off for the task or
 *   in the user's settings; then it stays and is marked "Not moved" (AC-14).
 */
internal fun checkDue(input: PlanInput): DueCheck {
    val tasksById = input.tasks.associateBy { it.id }
    val toReplan = mutableListOf<Occurrence>()
    val occurrences =
        input.occurrences.map { occurrence ->
            if (occurrence.status != OccurrenceStatus.PLANNED) return@map occurrence
            val task = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
            when {
                task.anchored && dayEnded(input, occurrence.date) -> {
                    occurrence.copy(status = OccurrenceStatus.MISSED)
                }

                task.anchored -> {
                    occurrence
                }

                !hasPassed(input, occurrence) -> {
                    occurrence
                }

                autoMoveOff(input, task) -> {
                    occurrence.copy(notMoved = true)
                }

                else -> {
                    toReplan += occurrence
                    occurrence
                }
            }
        }
    return DueCheck(occurrences, toReplan)
}

private fun autoMoveOff(
    input: PlanInput,
    task: Task,
): Boolean = task.autoMoveOff || !input.settings.autoMove

/** Minutes from the start of [date] to now; negative if [date] is after today. */
private fun minutesSinceStartOf(
    input: PlanInput,
    date: LocalDate,
): Long = date.daysUntil(input.now.date).toLong() * MINUTES_PER_DAY + input.now.time.minuteOfDay

/** True once the waking hours of [date] have ended; exactly at the end counts as ended. */
internal fun dayEnded(
    input: PlanInput,
    date: LocalDate,
): Boolean {
    val end = input.waking.on(date.dayOfWeek).end
    return minutesSinceStartOf(input, date) >= end.minuteOfDay
}

/**
 * True during the grace period after the mark as done of [occurrence] was taken
 * back (spec 003 AC-39a): the planner leaves it where it is until that ends.
 */
internal fun takenBackJustNow(
    input: PlanInput,
    occurrence: Occurrence,
): Boolean {
    val takenBackAt = occurrence.takenBackAt ?: return false
    val graceEnd = takenBackAt.time.minuteOfDay + input.settings.gracePeriod.inWholeMinutes
    return minutesSinceStartOf(input, takenBackAt.date) < graceEnd
}

/** True once a movable occurrence's slot or day has passed (AC-11, AC-12). */
private fun hasPassed(
    input: PlanInput,
    occurrence: Occurrence,
): Boolean {
    val start = occurrence.postponedTo ?: occurrence.time
    return when {
        takenBackJustNow(input, occurrence) -> {
            false
        }

        start == null -> {
            dayEnded(input, occurrence.date)
        }

        else -> {
            val graceEnd = start.minuteOfDay + input.settings.gracePeriod.inWholeMinutes
            minutesSinceStartOf(input, occurrence.date) >= graceEnd
        }
    }
}
