// What Plan shows of a day, a task and a move (slice 005 AC-24), worked out by [HelperPlanView].
@file:Suppress("ktlint:standard:filename")

package app.stow.client.helper

import app.stow.api.ActorDto
import app.stow.api.MoveTargetDto
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperTaskDto
import app.stow.client.views.BusyItem
import app.stow.client.views.MoveWhy
import app.stow.client.views.SubtaskProgress
import app.stow.domain.Priority
import app.stow.domain.TaskType
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant

/**
 * One day of Plan. [tasks] are those with a time, in time order, then the others in the order of Today's "Any
 * time"; done, skipped and missed ones keep their place. [busy] is in start order.
 */
data class HelperPlanDay(
    val date: LocalDate,
    val isToday: Boolean,
    val load: HelperDayDto,
    val tasks: List<HelperTaskRow>,
    val busy: List<BusyItem>,
)

/**
 * One occurrence of a shared task, with the values changed for this one time where there are any. [lastMove] is the
 * last move to its day when it is [moved] and the helper may see the move history, else null. [progress] is null
 * without subtasks and while the user has turned it off for the whole app (AC-47).
 */
data class HelperTaskRow(
    val taskId: String,
    val repeatDate: LocalDate,
    val date: LocalDate,
    val time: LocalTime?,
    val title: String,
    val energy: Int,
    val durationMinutes: Int,
    val note: String?,
    val priority: Priority,
    val anchored: Boolean,
    val type: TaskType,
    val pictogram: String?,
    val status: HelperTaskStatus,
    val moved: Boolean,
    val notMoved: Boolean,
    val lastMove: HelperMove?,
    val progress: SubtaskProgress?,
)

enum class HelperTaskStatus {
    PLANNED,

    /** Planned, and its start time has passed. */
    NOT_MARKED,
    DONE,
    SKIPPED,
    MISSED,
}

/** An opened task; [history] is newest first, and null when the helper may not see it (AC-20). */
data class HelperTaskDetails(
    val row: HelperTaskRow,
    val task: HelperTaskDto,
    val history: List<HelperMove>?,
)

/** One move; [why] names no task when room was made for one the helper cannot see (AC-17). */
data class HelperMove(
    val id: Long,
    val fromDate: LocalDate,
    val fromTime: LocalTime?,
    val to: MoveTargetDto,
    val why: MoveWhy,
    val actor: ActorDto,
    val madeAt: Instant,
)
