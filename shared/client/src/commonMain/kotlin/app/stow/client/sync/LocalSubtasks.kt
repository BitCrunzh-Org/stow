// Subtasks in the shown plan and local apply of MarkSubtask (spec 006 AC-4, AC-9, AC-2 client side).
@file:Suppress("ktlint:standard:filename")

package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.SubtaskDto
import app.stow.api.TaskDto
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** The shown task's subtasks in order; empty for a task without subtasks or no such task (AC-9). */
fun ShownPlan.subtasks(taskId: String): List<SubtaskDto> = tasks.firstOrNull { it.id == taskId }?.subtasks.orEmpty()

/**
 * The ids ticked on the occurrence of [taskId] with [repeatDate] that are
 * still in the task's list (AC-4, AC-9); empty when there is no such
 * occurrence. An occurrence is named by its repeat date, also when moved.
 */
fun ShownPlan.subtasksDone(
    taskId: String,
    repeatDate: LocalDate,
): Set<String> {
    val ids = subtasks(taskId).map { it.id }.toSet()
    val occurrence = occurrences.firstOrNull { it.taskId == taskId && it.repeatDate == repeatDate }
    return occurrence
        ?.subtasksDone
        .orEmpty()
        .filter { it in ids }
        .toSet()
}

/**
 * Sets or clears one subtask's mark on one occurrence, by the server's rules
 * (spec 006 AC-3): not applied when the task, the subtask or the occurrence
 * is unknown, or the occurrence is not Planned and not Missed within the
 * late-marking limit. Ticking a ticked subtask keeps one mark. It never
 * changes the occurrence's status and moves nothing.
 */
internal fun ShownPlan.markSubtask(
    action: Action.MarkSubtask,
    now: Now,
): ShownPlan? {
    val task = tasks.firstOrNull { it.id == action.taskId }
    val occurrence = occurrences.firstOrNull { it.taskId == action.taskId && it.repeatDate == action.repeatDate }
    val lateMarkingDays = settings?.lateMarkingDays
    if (task == null || occurrence == null || lateMarkingDays == null) return null
    val oldest = now.date.minus(lateMarkingDays, DateTimeUnit.DAY)
    val open =
        occurrence.status == OccurrenceStatus.PLANNED ||
            (occurrence.status == OccurrenceStatus.MISSED && occurrence.date >= oldest)
    val known = task.subtasks.any { it.id == action.subtaskId }
    return if (open && known) withMark(occurrence, action) else null
}

/** [this] plan with [action]'s mark set or cleared on [occurrence]; ticking a ticked subtask keeps one mark. */
private fun ShownPlan.withMark(
    occurrence: OccurrenceDto,
    action: Action.MarkSubtask,
): ShownPlan {
    val marked = occurrence.subtasksDone
    val marks =
        when {
            !action.done -> marked.filter { it != action.subtaskId }
            action.subtaskId in marked -> marked
            else -> marked + action.subtaskId
        }
    val changed = occurrence.copy(subtasksDone = marks)
    return copy(occurrences = occurrences.map { if (it === occurrence) changed else it })
}

/** [this] plan with the marks of subtasks [task] no longer has dropped from its occurrences (AC-2). */
internal fun ShownPlan.withMarksKeptFor(task: TaskDto): ShownPlan {
    val ids = task.subtasks.map { it.id }.toSet()
    return copy(
        occurrences =
            occurrences.map { occurrence ->
                if (occurrence.taskId != task.id || occurrence.subtasksDone.all { it in ids }) {
                    occurrence
                } else {
                    occurrence.copy(subtasksDone = occurrence.subtasksDone.filter { it in ids })
                }
            },
    )
}
