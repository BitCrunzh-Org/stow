package app.stow.client.store

import app.stow.api.OccurrenceDto
import app.stow.api.SubtaskDto
import app.stow.api.TaskDto
import app.stow.client.store.db.StowQueries
import kotlinx.datetime.LocalDate

/**
 * The subtask lists and done marks of the server copy (spec 006 AC-4, AC-5)
 * in the `subtask` and `subtask_done` tables. The task and occurrence json
 * rows keep neither, so these tables are the one place they live. A mark
 * goes with its subtask, as on the server: a list that drops a subtask drops
 * its marks. Callers run these inside the store's transaction.
 */
internal class SubtaskRows(
    private val queries: StowQueries,
) {
    /** Replaces the stored list of [task] with its list, in order; returns the task to keep as json, without it. */
    fun putListOf(task: TaskDto): TaskDto {
        queries.deleteSubtasksOf(task.id)
        task.subtasks.forEachIndexed { position, subtask ->
            queries.putSubtask(task.id, subtask.id, subtask.title, position.toLong())
        }
        return task.copy(subtasks = emptyList())
    }

    /** Replaces the stored marks of [occurrence]; returns the occurrence to keep as json, without them. */
    fun putMarksOf(occurrence: OccurrenceDto): OccurrenceDto {
        val repeatDate = occurrence.repeatDate.toString()
        queries.deleteSubtaskDoneOf(occurrence.taskId, repeatDate)
        occurrence.subtasksDone.distinct().forEach { queries.putSubtaskDone(occurrence.taskId, repeatDate, it) }
        return occurrence.copy(subtasksDone = emptyList())
    }

    /**
     * Deletes the marks of a deleted [occurrence] (spec 006 AC-5), unless one of [keptBy] (the same feed's
     * occurrences) has its task and repeat date: then the marks are that occurrence's.
     */
    fun dropMarksOf(
        occurrence: OccurrenceDto,
        keptBy: List<OccurrenceDto>,
    ) {
        if (keptBy.any { it.taskId == occurrence.taskId && it.repeatDate == occurrence.repeatDate }) return
        queries.deleteSubtaskDoneOf(occurrence.taskId, occurrence.repeatDate.toString())
    }

    /** Deletes the list of a deleted task; its marks go with [dropOrphanMarks]. */
    fun deleteListOf(taskId: String) {
        queries.deleteSubtasksOf(taskId)
    }

    /** Drops the marks of subtasks no stored task has. */
    fun dropOrphanMarks() {
        queries.deleteOrphanSubtaskDone()
    }

    fun deleteAll() {
        queries.deleteAllSubtasks()
        queries.deleteAllSubtaskDone()
    }

    /** [tasks] with their stored lists. */
    fun withLists(tasks: List<TaskDto>): List<TaskDto> {
        val lists =
            queries
                .subtasksInOrder()
                .executeAsList()
                .groupBy({ it.task_id }, { SubtaskDto(id = it.id, title = it.title) })
        return tasks.map { it.copy(subtasks = lists[it.id].orEmpty()) }
    }

    /** [occurrences] with their stored marks, found by task and repeat date. */
    fun withMarks(occurrences: List<OccurrenceDto>): List<OccurrenceDto> {
        val marks =
            queries
                .allSubtaskDone()
                .executeAsList()
                .groupBy({ it.task_id to LocalDate.parse(it.repeat_date) }, { it.subtask_id })
        return occurrences.map { it.copy(subtasksDone = marks[it.taskId to it.repeatDate].orEmpty()) }
    }
}
