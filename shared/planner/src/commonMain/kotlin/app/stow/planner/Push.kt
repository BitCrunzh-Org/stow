// Named Push.kt as in plan.md: it holds the push preview and which occurrences a push moves.
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename")

package app.stow.planner

import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus

/** What "Push the rest of today" would do (AC-20): the occurrences [moving] to later days and those [staying]. */
data class PushPreview(
    val moving: List<Occurrence>,
    val staying: List<Occurrence>,
)

/**
 * The preview of a push (AC-20): of the Planned occurrences on today, the
 * movable ones (including those with auto-move off, as the user asked for the
 * push) move and the Anchored ones stay. Occurrences that are done, skipped,
 * waiting and so on, or on other days, are not listed. Both lists keep the
 * input order. [Planner.pushRestOfDay] moves exactly the moving ones.
 */
internal fun previewPush(input: PlanInput): PushPreview {
    val moving = pushIndices(input, anchored = false).map(input.occurrences::get)
    val staying = pushIndices(input, anchored = true).map(input.occurrences::get)
    return PushPreview(moving, staying)
}

/** Indices of the Planned occurrences on today whose task is [anchored] (the movable ones by default). */
internal fun pushIndices(
    input: PlanInput,
    anchored: Boolean = false,
): List<Int> {
    val tasksById = input.tasks.associateBy { it.id }
    return input.occurrences.indices.filter { index ->
        val occurrence = input.occurrences[index]
        val task = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
        occurrence.date == input.now.date &&
            occurrence.status == OccurrenceStatus.PLANNED &&
            task.anchored == anchored
    }
}
