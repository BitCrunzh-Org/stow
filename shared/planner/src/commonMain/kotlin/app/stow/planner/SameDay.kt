package app.stow.planner

import app.stow.domain.Occurrence
import app.stow.domain.Task

/** True if [occurrence] is on today and today has not ended, so one due now is re-planned the same day (AC-11). */
internal fun isBeforeDayEnd(
    input: PlanInput,
    occurrence: Occurrence,
): Boolean = occurrence.date == input.now.date && !dayEnded(input, occurrence.date)

/**
 * The slot later today for [missed], a fixed-time occurrence of [task] on today
 * that is re-planned the same day (AC-10, owner 2026-12-25), or null if none
 * fits: the nearest on the 30-minute grid, strictly after now, in the time of
 * day its time falls in or is nearest to, else at any time. How near the next
 * repeat is makes no difference on the same day (AC-19); the Done by date does.
 */
internal fun findSlotLaterToday(
    input: PlanInput,
    task: Task,
    missed: Occurrence,
): Slot? {
    val today = listOf(input.now.date)
    val missedTime = missed.time
    if (missedTime == null || task.time == null) return nearestSlot(input, task, today)
    val times = input.settings.timesOfDay
    val inTimeOfDay =
        times.rangeOf(times.nearest(missedTime))?.let { range ->
            nearestOnGrid(input, task, today) { _, time -> time in range }
        }
    return inTimeOfDay ?: nearestOnGrid(input, task, today) { _, _ -> true }
}
