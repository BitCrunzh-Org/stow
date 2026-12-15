package app.stow.planner

import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task

/**
 * [this] task as it is planned for [occurrence]: without its Done by date when
 * the occurrence ignores it, as one re-planned by hand after it expired does
 * (spec 002 AC-15, #57), so it is placed after that date and never expires
 * again; and with the energy and duration changed for that one time (spec 003
 * AC-48). Every other occurrence of the task keeps the task's values.
 */
internal fun Task.forOccurrence(occurrence: Occurrence): Task {
    val ignored = occurrence.ignoresDoneBy && doneBy != null
    val withoutDoneBy = if (ignored) copy(doneBy = null) else this
    val overrides = occurrence.overrides ?: return withoutDoneBy
    return withoutDoneBy.copy(
        energy = overrides.energy ?: energy,
        duration = overrides.duration ?: duration,
    )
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
 * occurrences become Missed instead (AC-13). Auto-move off (AC-14) makes no
 * difference: expiring is not a move to another slot, so a Planned occurrence
 * with auto-move off expires too.
 */
internal fun expiresNow(
    input: PlanInput,
    task: Task,
    occurrence: Occurrence,
): Boolean {
    val doneBy = task.doneBy
    if (task.anchored || doneBy == null || !dayEnded(input, doneBy)) return false
    return occurrence.status == OccurrenceStatus.WAITING || occurrence.status == OccurrenceStatus.PLANNED
}

/**
 * True if [occurrence] is waiting because it was taken off today (AC-10 with
 * the owner's answer to #39, AC-20): it went on the waiting list today from a
 * slot on today, so it was pushed off today or its fixed time today passed.
 * Such an occurrence is never placed later the same day, only from tomorrow on.
 *
 * The planner keeps no memory between runs, so this is read from the stored
 * fields alone: the occurrence is Waiting, still dated today, and its
 * [Occurrence.waitingSince] is today. Nothing else puts an occurrence dated
 * today on the waiting list today: making room never moves one on today aside
 * (AC-16), and one due from an earlier day keeps that earlier date.
 */
internal fun takenOffToday(
    now: Now,
    occurrence: Occurrence,
): Boolean =
    occurrence.status == OccurrenceStatus.WAITING &&
        occurrence.date == now.date &&
        occurrence.waitingSince?.date == now.date
