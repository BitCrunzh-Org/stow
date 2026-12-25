// Named Room.kt as in plan.md: it holds making room.
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename")

package app.stow.planner

import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.Task
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/** A High task whose nearest slot is more than this many days away may make room (AC-16). */
private const val HIGH_PRIORITY_REACH_DAYS = 2

/** Room made in [slot] by moving the occurrences at [movedAside] (indices into the working list) aside. */
internal data class Room(
    val slot: Slot,
    val movedAside: List<Int>,
)

/**
 * True if [task] cannot otherwise be placed in time (AC-16): with [nearest] as
 * its nearest slot it would miss its Done by date, or it is High and its
 * nearest slot is more than 2 days away (or there is none).
 */
internal fun mayMakeRoom(
    now: Now,
    task: Task,
    nearest: Slot?,
): Boolean {
    val missesDoneBy = nearest == null && task.doneBy != null
    val highAndFar =
        task.priority == Priority.HIGH &&
            (nearest == null || now.date.daysUntil(nearest.date) > HIGH_PRIORITY_REACH_DAYS)
    return missesDoneBy || highAndFar
}

/**
 * Room for the occurrence at [placing] in [working], made by moving lower
 * priority occurrences aside (AC-16), or null if none can be made in time.
 *
 * Days are tried from tomorrow up to the Done by date, for a High task at most
 * 2 days ahead, and never past the look-ahead or [lastDay] (AC-19). On a day it moves as few
 * occurrences as possible; among equally few, the lowest priority and those
 * without a Done by date go first. It never moves aside Anchored, hand-placed or
 * auto-move-off occurrences, ones of the same or higher priority, ones on today,
 * ones whose mark as done was just taken back (spec 003 AC-39a),
 * or ones in [locked] (already placed or moved aside in this run).
 */
internal fun findRoom(
    input: PlanInput,
    working: List<Occurrence>,
    placing: Int,
    locked: Set<Int>,
    lastDay: LocalDate? = null,
): Room? {
    val tasksById = input.tasks.associateBy { it.id }
    val taskOf = { occurrence: Occurrence ->
        val task = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
        task.forOccurrence(occurrence)
    }
    val task = taskOf(working[placing])
    val firstDay = input.now.date.plus(1, DateTimeUnit.DAY)
    val lastRoom = listOfNotNull(lastRoomDay(input, task), lastDay).min()
    if (lastRoom < firstDay) return null
    val asideOrder =
        compareBy<Int> { taskOf(working[it]).priority }
            .thenBy { taskOf(working[it]).doneBy != null }
    return generateSequence(firstDay) { it.plus(1, DateTimeUnit.DAY) }
        .takeWhile { it <= lastRoom }
        .firstNotNullOfOrNull { date ->
            val candidates =
                working.indices
                    .filter { it != placing && it !in locked }
                    .filter { mayMoveAside(input, working[it], taskOf(working[it]), task, date) }
                    .sortedWith(asideOrder)
            roomOn(input, working, placing, task, date, candidates)
        }
}

private fun lastRoomDay(
    input: PlanInput,
    task: Task,
): LocalDate {
    val today = input.now.date
    val highReach = if (task.priority == Priority.HIGH) today.plus(HIGH_PRIORITY_REACH_DAYS, DateTimeUnit.DAY) else null
    return listOfNotNull(task.doneBy, highReach, today.plus(input.settings.lookAheadDays, DateTimeUnit.DAY)).min()
}

private fun mayMoveAside(
    input: PlanInput,
    occurrence: Occurrence,
    owner: Task,
    task: Task,
    date: LocalDate,
): Boolean =
    occurrence.date == date &&
        date != input.now.date &&
        occurrence.status == OccurrenceStatus.PLANNED &&
        !owner.anchored &&
        !occurrence.handPlaced &&
        !takenBackJustNow(input, occurrence) &&
        !owner.autoMoveOff &&
        input.settings.autoMove &&
        owner.priority < task.priority

/** The fewest of [candidates], in their order, whose removal lets [task] fit on [date]. */
@Suppress("LongParameterList")
private fun roomOn(
    input: PlanInput,
    working: List<Occurrence>,
    placing: Int,
    task: Task,
    date: LocalDate,
    candidates: List<Int>,
): Room? {
    val slotWithout = { removed: List<Int> ->
        val left = working.filterIndexed { index, _ -> index != placing && index !in removed }
        findSlotOn(input.copy(occurrences = left), task, date)
    }
    if (candidates.isEmpty() || slotWithout(candidates) == null) return null
    return (1..candidates.size)
        .asSequence()
        .flatMap { combinations(candidates, it) }
        .firstNotNullOfOrNull { removed -> slotWithout(removed)?.let { Room(it, removed) } }
}

/** Every choice of [size] of [items], keeping their order, earlier items preferred. */
private fun <T> combinations(
    items: List<T>,
    size: Int,
): Sequence<List<T>> =
    if (size == 0) {
        sequenceOf(emptyList())
    } else {
        items.indices.asSequence().flatMap { first ->
            combinations(items.subList(first + 1, items.size), size - 1).map { listOf(items[first]) + it }
        }
    }
