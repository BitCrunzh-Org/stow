// Named Due.kt as in plan.md: it holds the due check and its result.
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename")

package app.stow.planner

import app.stow.domain.MissedTasks
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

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
 * - Movable: passed as the user's setting for missed tasks says (AC-11), or
 *   once its day's waking hours have ended when open for the day (AC-12), see
 *   [passesAt].
 * - None has passed during the grace period after its mark as done was taken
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

                !hasPassed(input, task, occurrence) -> {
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

/** True once a movable occurrence of [task] has passed (AC-11, AC-12, see [passesAt]). */
private fun hasPassed(
    input: PlanInput,
    task: Task,
    occurrence: Occurrence,
): Boolean =
    !takenBackJustNow(input, occurrence) &&
        LocalDateTime(input.now.date, input.now.time) >= passesAt(task, occurrence, input.settings, input.waking)

/**
 * When a movable [occurrence] of [task] passes, on the user's clock. It should be
 * finished at its last postponed time, or else its time, plus its duration (the
 * one changed for this time counts).
 *
 * - Fixed-time and re-planned the same day ([isReplannedSameDay]): when the
 *   grace period has passed after that (AC-11).
 * - Any other fixed-time one: when its day has ended and it should be finished,
 *   which may be after midnight (AC-11).
 * - Open for the day: when its day has ended (AC-12).
 */
internal fun passesAt(
    task: Task,
    occurrence: Occurrence,
    settings: UserSettings,
    waking: WakingHours,
): LocalDateTime {
    val planned = task.forOccurrence(occurrence)
    val dayEnd =
        waking
            .on(occurrence.date.dayOfWeek)
            .end.minuteOfDay
            .toLong()
    val start = occurrence.postponedTo ?: occurrence.time
    val finish = start?.let { it.minuteOfDay + planned.duration.inWholeMinutes }
    val minutes =
        when {
            finish == null -> dayEnd
            isReplannedSameDay(planned, occurrence, settings) -> finish + settings.gracePeriod.inWholeMinutes
            else -> maxOf(dayEnd, finish)
        }
    val minuteOfDay = (minutes % MINUTES_PER_DAY).toInt()
    return LocalDateTime(
        occurrence.date.plus(minutes / MINUTES_PER_DAY, DateTimeUnit.DAY),
        LocalTime(minuteOfDay / MINUTES_PER_HOUR, minuteOfDay % MINUTES_PER_HOUR),
    )
}

/** Whether [occurrence], [planned] as its task is for it, does not wait for the end of its day (AC-11). */
private fun isReplannedSameDay(
    planned: Task,
    occurrence: Occurrence,
    settings: UserSettings,
): Boolean =
    when (settings.missedTasks) {
        MissedTasks.END_OF_DAY -> false
        MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY -> planned.doneBy == occurrence.date
        MissedTasks.SAME_DAY -> true
    }
