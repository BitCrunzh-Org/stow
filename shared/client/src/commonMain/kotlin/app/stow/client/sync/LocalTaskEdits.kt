// Local apply of the task actions: add, edit, delete and unanchor (plan 003 "sync/LocalApply.kt").
@file:Suppress("ktlint:standard:filename")

package app.stow.client.sync

import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.api.toDto
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.occurrencesBetween
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus

/**
 * Adds [task] under the id the phone gave it, with its occurrences of the
 * look-ahead window as the server makes them. Not applied when the plan has
 * a task with that id already or the domain refuses the task. Before the
 * plan settings exist the task has no occurrences yet, as on the server.
 */
internal fun ShownPlan.addTask(
    task: TaskDto,
    now: Now,
): ShownPlan? {
    val domain = task.toDomainOrNull()
    if (domain == null || tasks.any { it.id == task.id }) return null
    return copy(tasks = tasks + task, occurrences = occurrences + windowOf(domain, emptyMap(), now))
}

/**
 * Replaces the task, if the plan has it. Its occurrences from today on that
 * nothing has touched yet are made again from the edited task (as the server
 * does), keeping their ids, subtask marks and when a mark as done was taken
 * back (AC-39a), which do not count as a touch; all others stay as they are. Without plan settings nothing is made
 * again. Marks of subtasks the edited list no longer has are dropped on every
 * occurrence (spec 006 AC-2); a list the domain refuses (two subtasks under
 * one id) is not applied. Who added the task stays as the plan has it (spec 005
 * AC-41): the server ignores that in an edit.
 */
internal fun ShownPlan.editTask(
    task: TaskDto,
    now: Now,
): ShownPlan? {
    val domain = task.toDomainOrNull()
    if (domain == null || tasks.none { it.id == task.id }) return null
    val untouched =
        occurrences.filter {
            settings != null && it.taskId == task.id && it.repeatDate >= now.date &&
                it.copy(subtasksDone = emptyList(), takenBackAt = null) ==
                fresh(it.id, it.taskId, it.repeatDate, it.time)
        }
    val edited = tasks.map { if (it.id == task.id) task.copy(addedBy = it.addedBy) else it }
    val kept = copy(tasks = edited, occurrences = occurrences - untouched)
    val before = untouched.associateBy { it.repeatDate }
    val remade =
        kept.windowOf(domain, before.mapValues { it.value.id }, now).map {
            val old = before[it.repeatDate]
            it.copy(subtasksDone = old?.subtasksDone.orEmpty(), takenBackAt = old?.takenBackAt)
        }
    return kept.copy(occurrences = kept.occurrences + remade).withMarksKeptFor(task)
}

/** Removes the task and its occurrences, if the plan has it. */
internal fun ShownPlan.deleteTask(taskId: String): ShownPlan? =
    if (tasks.none { it.id == taskId }) {
        null
    } else {
        copy(tasks = tasks.filter { it.id != taskId }, occurrences = occurrences.filter { it.taskId != taskId })
    }

/** Makes an Anchored task an ordinary one; not applied to a task that is missing or not Anchored. */
internal fun ShownPlan.unanchor(taskId: String): ShownPlan? =
    if (tasks.none { it.id == taskId && it.anchored }) {
        null
    } else {
        copy(tasks = tasks.map { if (it.id == taskId) it.copy(anchored = false) else it })
    }

/** The domain task, or null for values the domain refuses (such as energy 4). */
internal fun TaskDto.toDomainOrNull(): Task? =
    try {
        toDomain()
    } catch (ignored: IllegalArgumentException) {
        null
    }

/**
 * The missing occurrences of [task] in the look-ahead window, as the server
 * makes them: each repeat date from today to today + look-ahead that has none
 * in the plan yet, and a one-off task's single occurrence (also when its day
 * has passed) if it has none at all. None before the plan settings exist.
 * An occurrence takes its id from [ids] by repeat date, else a new one.
 */
private fun ShownPlan.windowOf(
    task: Task,
    ids: Map<LocalDate, String>,
    now: Now,
): List<OccurrenceDto> {
    val lookAhead = settings?.lookAheadDays ?: return emptyList()
    val last = now.date.plus(lookAhead, DateTimeUnit.DAY)
    val have = occurrences.filter { it.taskId == task.id.value }.map { it.repeatDate }.toSet()
    val fresh =
        when {
            task.repeat != RepeatRule.None -> occurrencesBetween(task, now.date, last).filter { it.date !in have }
            have.isEmpty() -> occurrencesBetween(task, minOf(task.date, now.date), last)
            else -> emptyList()
        }
    val taken = occurrences.map { it.id }.toMutableSet()
    return fresh.map { occurrence ->
        val id = ids[occurrence.date] ?: newOccurrenceId(occurrence, taken)
        taken += id
        occurrence.toDto(id, occurrence.date)
    }
}

/**
 * A new occurrence id made on the phone: deterministic (no randomness), from
 * the task id and repeat date, and not one of [taken]. The server keeps its
 * own ids; the phone's are replaced by them on the next pull.
 */
private fun newOccurrenceId(
    occurrence: Occurrence,
    taken: Set<String>,
): String {
    val base = "local:${occurrence.taskId.value}:${occurrence.date}"
    return generateSequence(1) { it + 1 }
        .map { if (it == 1) base else "$base:$it" }
        .first { it !in taken }
}

/** A fresh occurrence as the repeat rule makes it, to tell whether one was ever touched. */
private fun fresh(
    id: String,
    taskId: String,
    repeatDate: LocalDate,
    time: LocalTime?,
): OccurrenceDto = Occurrence(TaskId(taskId), repeatDate, time).toDto(id, repeatDate)
