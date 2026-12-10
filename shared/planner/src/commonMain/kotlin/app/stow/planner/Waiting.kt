package app.stow.planner

import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.nextOccurrenceAfter

/**
 * True if [occurrence], on the waiting list, is a repeating occurrence whose
 * series' next occurrence has arrived (AC-17): the next occurrence after its
 * date is dated today or earlier. It is then cancelled instead of tried again.
 * A one-off task has no next occurrence and is never cancelled here.
 */
internal fun nextRepeatArrived(
    now: Now,
    task: Task,
    occurrence: Occurrence,
): Boolean {
    val next = nextOccurrenceAfter(task, occurrence.date)
    return occurrence.status == OccurrenceStatus.WAITING && next != null && next.date <= now.date
}

/**
 * Where [occurrence] goes when it found no slot and no room could be made
 * (AC-18): if [task] has a Done by date of today or later, that day, even if
 * it becomes over. The occurrence keeps its time (none when open for the day).
 * Null when there is no Done by date or it has passed; the occurrence then
 * goes to the waiting list. (One whose Done by day has ended has already
 * expired before it is placed, see [expiresNow].)
 */
internal fun doneByFallback(
    now: Now,
    task: Task,
    occurrence: Occurrence,
): Slot? {
    val doneBy = task.doneBy ?: return null
    return if (doneBy >= now.date) Slot(doneBy, occurrence.time) else null
}

/**
 * True if [occurrence] of [task] expires at `now` (AC-18a): the task is
 * movable, the occurrence is Planned or Waiting, and the task's Done by day has
 * ended, that is the end of that day's waking hours, exactly at the end
 * counting as ended (the same day end as for AC-12 and AC-13). Anchored
 * occurrences become Missed instead (AC-13).
 *
 * The spec does not say what happens to a Planned occurrence with auto-move
 * off (AC-14) whose Done by day has ended; it keeps its AC-14 behaviour (it
 * stays, marked "Not moved") and does not expire.
 */
internal fun expiresNow(
    input: PlanInput,
    task: Task,
    occurrence: Occurrence,
): Boolean {
    val doneBy = task.doneBy
    if (task.anchored || doneBy == null || !dayEnded(input, doneBy)) return false
    return when (occurrence.status) {
        OccurrenceStatus.WAITING -> true
        OccurrenceStatus.PLANNED -> !task.autoMoveOff && input.settings.autoMove
        else -> false
    }
}
