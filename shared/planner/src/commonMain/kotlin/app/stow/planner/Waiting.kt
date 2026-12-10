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
 * (AC-18): if [task] has a Done by date after today, that day, even if it
 * becomes over. The occurrence keeps its time (none when open for the day).
 * Null when there is no Done by date or it is today or has passed; the
 * occurrence then goes to the waiting list.
 */
internal fun doneByFallback(
    now: Now,
    task: Task,
    occurrence: Occurrence,
): Slot? {
    val doneBy = task.doneBy ?: return null
    return if (doneBy > now.date) Slot(doneBy, occurrence.time) else null
}
