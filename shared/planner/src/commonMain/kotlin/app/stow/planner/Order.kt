// Named Order.kt as in plan.md: it holds the placement order.
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename")

package app.stow.planner

import app.stow.domain.Occurrence
import app.stow.domain.Task

/**
 * The order in which occurrences that need a slot are placed (AC-15): priority
 * High, Normal, Low; then the nearest Done by date, one with a Done by date
 * before one without; then the most times moved; then lower energy first;
 * then planned order: the earlier old date, then the earlier old time, with an
 * occurrence open for the day after the fixed-time ones on the same date.
 * An occurrence that ignores its Done by date counts as one without (see
 * [forOccurrence]). Occurrences equal on all of these compare as equal, so a
 * stable sort keeps their input order.
 */
internal fun placementOrder(tasks: List<Task>): Comparator<Occurrence> {
    val tasksById = tasks.associateBy { it.id }
    val taskOf = { occurrence: Occurrence ->
        val task = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
        task.forOccurrence(occurrence)
    }
    return compareByDescending<Occurrence> { taskOf(it).priority }
        .thenBy(nullsLast()) { taskOf(it).doneBy }
        .thenByDescending { it.moveCount }
        .thenBy { taskOf(it).energy.value }
        .thenBy { it.date }
        .thenBy(nullsLast()) { it.time }
}
