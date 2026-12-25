// What the helper can do with an opened task (slice 005 AC-31, AC-32, AC-34): pure, from the plan and the connection.

package app.stow.client.helper

import app.stow.api.Action
import app.stow.api.MoveTargetDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperPlan
import app.stow.client.views.ExpiredReason
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TimeMode
import app.stow.domain.helper.HelperAction
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus

enum class HelperTaskAction {
    MOVE,
    DONE,
    SKIP,

    /** Ticking its subtasks and taking a tick back (AC-47). */
    TICK,
}

private val WITH_ITS_TIME = setOf(HelperTaskAction.MOVE, HelperTaskAction.DONE, HelperTaskAction.SKIP)

object HelperTaskActions {
    /** What the helper may do with [opened] and it still fits. The server checks it again. */
    fun allowed(
        opened: HelperOpenedTask,
        connection: HelperConnectionResponse,
    ): Set<HelperTaskAction> {
        val fitting =
            when (val place = opened.place) {
                is HelperTaskPlace.InPlan -> if (place.row.status in MARKED) emptySet() else opened.inPlan()

                is HelperTaskPlace.Waiting -> WITH_ITS_TIME

                // A cancelled one cannot be planned again.
                is HelperTaskPlace.Expired -> if (place.isExpired()) setOf(HelperTaskAction.MOVE) else emptySet()

                is HelperTaskPlace.Later -> emptySet()
            }
        return fitting.filterTo(mutableSetOf()) { HelperActions.allows(it.asked(), connection, opened.task) }
    }

    /**
     * Whether the helper may take back that [opened] is done (AC-49). How late that can be is in the settings of
     * [plan], which not every helper gets; without them the server says no when it is too late.
     */
    fun canUnmark(
        plan: HelperPlan,
        opened: HelperOpenedTask,
        connection: HelperConnectionResponse,
        now: Now,
    ): Boolean {
        val row = (opened.place as? HelperTaskPlace.InPlan)?.row
        if (row?.status != HelperTaskStatus.DONE) return false
        val oldest = plan.planSettings?.let { now.date.minus(it.lateMarkingDays, DateTimeUnit.DAY) }
        val inTime = oldest == null || row.date >= oldest
        return inTime && HelperActions.allows(HelperAction.MARK_DONE, connection, opened.task)
    }

    private fun HelperOpenedTask.inPlan(): Set<HelperTaskAction> {
        val hasTicks = task.subtasks.isNotEmpty()
        return if (hasTicks) WITH_ITS_TIME + HelperTaskAction.TICK else WITH_ITS_TIME
    }

    /**
     * The ids of the moves of [opened] in [plan] that can be undone: a time of the task is where the move put it, as
     * `Planner.undoMoves` asks.
     */
    fun undoable(
        plan: HelperPlan,
        opened: HelperOpenedTask,
        connection: HelperConnectionResponse,
    ): Set<Long> {
        val task = opened.task
        if (!HelperActions.allows(HelperAction.UNDO_MOVES, connection, task)) return emptySet()
        val planned = plan.occurrences.filter { it.taskId == task.id && it.status == OccurrenceStatus.PLANNED }
        val slots = planned.map { MoveTargetDto.Slot(it.date, it.time) }
        val waits = plan.waiting.orEmpty().any { it.taskId == task.id }
        return plan.moves
            .orEmpty()
            .filter { it.taskId == task.id && (it.to in slots || (waits && it.to == MoveTargetDto.Waiting)) }
            .mapTo(mutableSetOf()) { it.id }
    }

    /**
     * Moves [opened] to [toDate], at [toTime] or its own time; a task open for the day has none. Empty when it is there
     * already or the day is over. The actions have blank ids.
     */
    fun move(
        opened: HelperOpenedTask,
        toDate: LocalDate,
        toTime: LocalTime?,
        now: Now,
    ): List<Action> {
        val repeatDate = opened.repeatDate
        val own = opened.timeOfDay()
        val time = if (opened.task.timeMode == TimeMode.OPEN_FOR_DAY) null else toTime ?: own
        val isThere = opened.isToBeDoneOn(toDate) && time == own
        if (repeatDate == null || toDate < now.date || isThere) return emptyList()
        val taskId = opened.task.id
        val move = Action.MoveByHand("", taskId, repeatDate, toDate, time)
        // The server moves none that is expired.
        val isExpired = opened.place is HelperTaskPlace.Expired
        return if (isExpired) listOf(Action.ReplanExpired("", taskId, repeatDate), move) else listOf(move)
    }

    private fun HelperTaskAction.asked(): HelperAction =
        when (this) {
            HelperTaskAction.MOVE -> HelperAction.MOVE_BY_HAND
            HelperTaskAction.DONE -> HelperAction.MARK_DONE
            HelperTaskAction.SKIP -> HelperAction.MARK_SKIPPED
            HelperTaskAction.TICK -> HelperAction.MARK_SUBTASK
        }

    private fun HelperTaskPlace.Expired.isExpired() = reason == ExpiredReason.DoneByPassed

    private val MARKED = setOf(HelperTaskStatus.DONE, HelperTaskStatus.SKIPPED)
}

/** The time of the day it is at, or that of the task when it has no place in the plan; null when open for the day. */
fun HelperOpenedTask.timeOfDay(): LocalTime? =
    when (val place = place) {
        is HelperTaskPlace.InPlan -> place.row.time
        else -> task.time.takeIf { task.timeMode == TimeMode.FIXED_TIME }
    }

private fun HelperOpenedTask.isToBeDoneOn(date: LocalDate): Boolean {
    val row = (place as? HelperTaskPlace.InPlan)?.row
    return row != null && row.status in TO_BE_DONE && row.date == date
}

/**
 * A day without room for a task: whether private tasks are part of its load, and the next day that has room, if any is
 * known.
 */
data class HelperFullDay(
    val partlyPrivate: Boolean,
    val nextWithRoom: LocalDate?,
)

/** Whether a day has room for a task, by its points and its number of tasks as the planner counts them (AC-31). */
object HelperDayRoom {
    /** Null when [toDate] has room for [opened], which may be in its load already, or [plan] does not tell of it. */
    fun fullDay(
        plan: HelperPlan,
        opened: HelperOpenedTask,
        toDate: LocalDate,
    ): HelperFullDay? {
        val day = plan.days.firstOrNull { it.date == toDate }
        if (day == null || opened.isToBeDoneOn(toDate) || day.hasRoomFor(opened)) return null
        val ownDate = (opened.place as? HelperTaskPlace.InPlan)?.row?.date
        val doneBy = opened.task.doneBy?.takeIf { toDate <= it }
        val next =
            plan.days.firstOrNull {
                val inTime = doneBy == null || it.date <= doneBy
                it.date > toDate && it.date != ownDate && inTime && it.hasRoomFor(opened)
            }
        return HelperFullDay(partlyPrivate = day.privateTasks > 0 || day.privateEnergy > 0, next?.date)
    }

    private fun HelperDayDto.hasRoomFor(task: HelperOpenedTask): Boolean {
        val hasPoints = energy + task.energy <= energyLimit
        return hasPoints && tasks + 1 <= taskLimit
    }
}
