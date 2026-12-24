package app.stow.domain.helper

import app.stow.domain.CheckInKind
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalTime

/** Whether what an alert says still holds in the plan of [input] (spec 005 AC-36). */
internal class AlertEnds(
    private val input: AlertInput,
) {
    private val tasks = input.tasks.associateBy { it.id }
    private val occurrences =
        input.occurrences.associate { (it.occurrence.taskId to it.repeatDate) to it.occurrence }

    /** Why an alert with these [facts] does not hold, null when it does. */
    fun endOf(facts: AlertFacts): AlertEnd? {
        val task = tasks[facts.taskId]
        val occurrence = occurrences[facts.taskId to facts.repeatDate]
        if (task == null || occurrence == null) return AlertEnd.DELETED
        return when (occurrence.status) {
            OccurrenceStatus.DONE -> AlertEnd.DONE
            OccurrenceStatus.SKIPPED -> AlertEnd.SKIPPED
            OccurrenceStatus.CANCELLED -> AlertEnd.CANCELLED
            else -> endWhileUnmarked(facts, task, occurrence)
        }
    }

    private fun endWhileUnmarked(
        facts: AlertFacts,
        task: Task,
        occurrence: Occurrence,
    ): AlertEnd? {
        val left = occurrence.status == OccurrenceStatus.WAITING || occurrence.date != facts.date
        return when (facts.kind) {
            // The end of the day does not mark a task, so these two hold after it.
            AlertKind.LATE -> {
                AlertEnd.MOVED.takeIf { left || task.fixedTimeOf(occurrence) != facts.time }
            }

            AlertKind.NOT_DONE -> {
                AlertEnd.MOVED.takeIf { left }
            }

            AlertKind.WAITING -> {
                endOfWaiting(occurrence)
            }

            // It holds also if the day gets room again: the planner had no other place for the task.
            AlertKind.DONE_BY_AT_RISK -> {
                when {
                    occurrence.dayWentBy() -> AlertEnd.EXPIRED
                    task.doneBy != facts.doneBy -> AlertEnd.DONE_BY_CHANGED
                    else -> AlertEnd.MOVED.takeIf { left }
                }
            }

            AlertKind.KEEPS_SLIDING -> {
                endOfSliding(task, occurrence)
            }
        }
    }

    private fun endOfWaiting(occurrence: Occurrence): AlertEnd? =
        when (occurrence.status) {
            OccurrenceStatus.WAITING -> null
            OccurrenceStatus.EXPIRED -> AlertEnd.EXPIRED
            else -> AlertEnd.PLACED
        }

    /** Moving once more does not answer the question; dismissing it does, as it is not asked again. */
    private fun endOfSliding(
        task: Task,
        occurrence: Occurrence,
    ): AlertEnd? =
        if (input.answers.any { it.kind == CheckInKind.KEEPS_SLIDING && it.taskId == task.id }) {
            AlertEnd.ANSWERED
        } else {
            AlertEnd.EXPIRED.takeIf { occurrence.dayWentBy() }
        }

    private fun Occurrence.dayWentBy() = status == OccurrenceStatus.EXPIRED || status == OccurrenceStatus.MISSED
}

/** An occurrence can still have a time from before its task was made open for the day. */
internal fun Task.fixedTimeOf(occurrence: Occurrence): LocalTime? {
    val hasFixedTime = timeMode == TimeMode.FIXED_TIME
    return occurrence.time.takeIf { hasFixedTime }
}
