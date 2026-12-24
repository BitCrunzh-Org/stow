// What the Tasks area shows (slice 005 AC-27), worked out by [HelperTasksView].
@file:Suppress("ktlint:standard:filename")

package app.stow.client.helper

import app.stow.api.helper.HelperProposalDto
import app.stow.api.helper.HelperTaskDto
import app.stow.client.views.ExpiredReason
import app.stow.domain.Priority
import app.stow.domain.TaskType
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** The lists of the Tasks area, one shown at a time. */
enum class HelperTaskList { ALL, WAITING, EXPIRED }

/** Which tasks the lists hold; an empty set lets all through, and a task must match both. */
data class HelperTaskFilter(
    val types: Set<TaskType> = emptySet(),
    val priorities: Set<Priority> = emptySet(),
) {
    val isOn: Boolean get() = types.isNotEmpty() || priorities.isNotEmpty()

    fun matches(task: HelperTaskDto): Boolean =
        (types.isEmpty() || task.type in types) && (priorities.isEmpty() || task.priority in priorities)
}

/**
 * All shared tasks in the order of their next day, those that repeat apart from the [single] ones; the [waiting]
 * ones, longest first, null when the helper may not see them (AC-20); and the [expired] ones, newest first. The
 * [proposals] wait for the user to approve them (AC-13), oldest first, and are in no other list.
 */
data class HelperTaskLists(
    val repeating: List<HelperListedTask>,
    val single: List<HelperListedTask>,
    val waiting: List<HelperWaitingTask>?,
    val expired: List<HelperExpiredTask>,
    val proposals: List<HelperProposalDto>,
)

/**
 * A task or series. [next] is the first occurrence of a series that is still to be done, or the one of a single
 * task. [day] is that of [next], or the first day of a task that starts after the look-ahead limit. [waits] when it
 * has no [next] because it is on the waiting list.
 */
data class HelperListedTask(
    val task: HelperTaskDto,
    val title: String,
    val energy: Int,
    val next: HelperTaskRow?,
    val day: LocalDate?,
    val waits: Boolean,
)

data class HelperWaitingTask(
    val task: HelperTaskDto,
    val repeatDate: LocalDate,
    val title: String,
    val waitingSince: LocalDateTime?,
)

data class HelperExpiredTask(
    val task: HelperTaskDto,
    val repeatDate: LocalDate,
    val title: String,
    val date: LocalDate,
    val reason: ExpiredReason,
)

/**
 * An opened task with the values it has at its [place]; [history] is as in [HelperTaskDetails]. [repeatDate] is that of
 * the time it is opened at, null for [HelperTaskPlace.Later]. [subtasksDone] are the ids of the task's subtasks that
 * are ticked for that time (AC-47).
 */
data class HelperOpenedTask(
    val task: HelperTaskDto,
    val repeatDate: LocalDate?,
    val place: HelperTaskPlace,
    val title: String,
    val energy: Int,
    val durationMinutes: Int,
    val note: String?,
    val history: List<HelperMove>?,
    val subtasksDone: Set<String>,
)

/** Where an opened task is. */
sealed interface HelperTaskPlace {
    data class InPlan(
        val row: HelperTaskRow,
    ) : HelperTaskPlace

    data class Waiting(
        val since: LocalDateTime?,
    ) : HelperTaskPlace

    data class Expired(
        val date: LocalDate,
        val reason: ExpiredReason,
    ) : HelperTaskPlace

    /** It has no time up to the look-ahead limit; [day] is its first day when that is later. */
    data class Later(
        val day: LocalDate?,
    ) : HelperTaskPlace
}
