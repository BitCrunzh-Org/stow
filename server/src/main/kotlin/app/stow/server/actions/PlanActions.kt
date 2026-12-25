package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.MoveReasonDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.api.toDto
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TimeMode
import app.stow.domain.coversEveryDay
import app.stow.domain.markedDone
import app.stow.domain.movedTo
import app.stow.domain.unmarkedDone
import app.stow.planner.Planner
import app.stow.server.store.MoveRows
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.PushId
import app.stow.server.store.TaskStore
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlin.time.Instant

/**
 * The plan actions of AC-15: mark done or skipped, take a mark as done back, postpone, move by
 * hand, unanchor, push, undo, re-plan an expired task and the plan settings,
 * postpone to another day (spec 003 AC-47) and edit one time (spec 003 AC-48).
 * Every function must run inside the caller's transaction, after the account
 * row is locked. A rejected action changes nothing (AC-16), and no action
 * moves an occurrence of a task that is Anchored (AC-18).
 */
internal class PlanActions(
    private val tasks: TaskStore,
    private val runs: PlanRuns,
) {
    private val undo = PlanUndo(tasks, runs)

    /** The result of a plan action by [by], or null for any other action. */
    fun applyInTransaction(
        by: Acting,
        action: Action,
        at: Instant,
    ): ActionResult? {
        val accountId = by.userId
        val reason =
            when (action) {
                is Action.Unanchor -> unanchor(tasks, accountId, action.taskId, at)
                is Action.UpdatePlanSettings -> PlanSettingsRows.put(accountId, action.settings, at).let { null }
                is Action.PushRestOfToday -> runs.push(accountId, action.date, at, pushAskedBy(by, action))
                is Action.UndoMoves -> undo.apply(by, action, at)
                else -> return applyToOccurrence(by, action, at)
            }
        return resultOf(action, reason)
    }

    /** The result of an action on one occurrence, or null for any other action. */
    private fun applyToOccurrence(
        by: Acting,
        action: Action,
        at: Instant,
    ): ActionResult? {
        val accountId = by.userId
        val reason =
            when (action) {
                is Action.MarkDone -> mark(accountId, action.taskId, action.repeatDate, OccurrenceStatus.DONE, at)
                is Action.UnmarkDone -> unmarkDone(accountId, action, at)
                is Action.MarkSkipped -> mark(accountId, action.taskId, action.repeatDate, OccurrenceStatus.SKIPPED, at)
                is Action.PostponeReminder -> postpone(accountId, action, at)
                is Action.MoveByHand -> moveByHand(by, action, at)
                is Action.ReplanExpired -> replanExpired(accountId, action, at)
                is Action.PostponeToAnotherDay -> postponeToAnotherDay(by, action, at)
                is Action.EditOccurrence -> editOccurrence(accountId, action, at)
                else -> return null
            }
        return resultOf(action, reason)
    }

    /** An occurrence an action names, with its task and the user's settings and "now". */
    private class Target(
        val occurrence: OccurrenceDto,
        val task: TaskDto,
        val settings: PlanSettingsDto,
        val now: Now,
    )

    /**
     * Runs [block] on the occurrence of [taskId] on [repeatDate] and gives its
     * result. `TASK_NOT_FOUND` when the account has no such task or occurrence
     * (AC-13, AC-16); `NOT_APPLICABLE` when it has the task but no plan
     * settings yet, as the plan cannot be worked out before them (PR #56 review).
     */
    private fun withTarget(
        accountId: Long,
        taskId: String,
        repeatDate: LocalDate,
        at: Instant,
        block: (Target) -> RejectReason?,
    ): RejectReason? {
        val task = tasks.getInTransaction(accountId, taskId)
        val settings = PlanSettingsRows.get(accountId)
        val occurrence =
            if (task == null || settings == null) {
                null
            } else {
                OccurrenceRows.find(accountId, taskId, repeatDate)
                    ?: runs.fillWindow(accountId, at).firstOrNull { it.taskId == taskId && it.repeatDate == repeatDate }
            }
        return when {
            task == null -> RejectReason.TASK_NOT_FOUND
            settings == null -> RejectReason.NOT_APPLICABLE
            occurrence == null -> RejectReason.TASK_NOT_FOUND
            else -> block(Target(occurrence, task, settings, nowIn(settings, at)))
        }
    }

    /** Marks done or skipped, also late up to the late-marking limit; a waiting one has no day to be late for. */
    private fun mark(
        accountId: Long,
        taskId: String,
        repeatDate: LocalDate,
        status: OccurrenceStatus,
        at: Instant,
    ): RejectReason? =
        withTarget(accountId, taskId, repeatDate, at) { target ->
            val occurrence = target.occurrence
            val oldest = target.now.date.minus(target.settings.lateMarkingDays, DateTimeUnit.DAY)
            when {
                occurrence.status !in MARKABLE -> RejectReason.NOT_APPLICABLE
                occurrence.status != OccurrenceStatus.WAITING && occurrence.date < oldest -> RejectReason.TOO_LATE
                status == OccurrenceStatus.DONE -> update(accountId, occurrence.changed { markedDone() }, at)
                else -> update(accountId, occurrence.copy(status = status, waitingSince = null), at)
            }
        }

    /**
     * Takes a mark as done back (spec 003 AC-39a), up to the late-marking limit
     * back; one made on the waiting list has no day to be late for. The planner
     * leaves the occurrence where it is until the grace period has passed again.
     */
    private fun unmarkDone(
        accountId: Long,
        action: Action.UnmarkDone,
        at: Instant,
    ): RejectReason? =
        withTarget(accountId, action.taskId, action.repeatDate, at) { target ->
            val occurrence = target.occurrence
            val oldest = target.now.date.minus(target.settings.lateMarkingDays, DateTimeUnit.DAY)
            val wasWaiting = occurrence.beforeDone?.status == OccurrenceStatus.WAITING
            when {
                occurrence.status != OccurrenceStatus.DONE -> {
                    RejectReason.NOT_APPLICABLE
                }

                !wasWaiting && occurrence.date < oldest -> {
                    RejectReason.TOO_LATE
                }

                else -> {
                    val before = occurrence.changed { unmarkedDone(target.task.anchored, target.now) }
                    update(accountId, before, at)
                }
            }
        }

    /**
     * Postpones a Planned fixed-time reminder of today by the minutes asked,
     * from now or from its time or last postponed time if later. It stays on
     * its slot (also when Anchored); re-planning waits for the grace period
     * after the postponed time. A postpone past midnight does not apply.
     */
    private fun postpone(
        accountId: Long,
        action: Action.PostponeReminder,
        at: Instant,
    ): RejectReason? =
        withTarget(accountId, action.taskId, action.repeatDate, at) { target ->
            val occurrence = target.occurrence
            val time = occurrence.time
            val applies = occurrence.status == OccurrenceStatus.PLANNED && occurrence.date == target.now.date
            val now = target.now.time.let { LocalTime(it.hour, it.minute) }
            val from = listOfNotNull(now, time, occurrence.postponedTo).max()
            val minute = from.hour * MINUTES_PER_HOUR + from.minute + action.minutes
            if (!applies || time == null || minute >= MINUTES_PER_DAY) {
                RejectReason.NOT_APPLICABLE
            } else {
                val to = LocalTime(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR)
                update(accountId, occurrence.copy(postponedTo = to), at)
            }
        }

    /**
     * Moves an occurrence by hand to any day from today on, also over
     * capacity, and stores the move as by hand by [by]. A task open for
     * the day stays without a time; a fixed-time one keeps its time unless a
     * new one is given.
     */
    private fun moveByHand(
        by: Acting,
        action: Action.MoveByHand,
        at: Instant,
    ): RejectReason? =
        withTarget(by.userId, action.taskId, action.repeatDate, at) { target ->
            val stored = target.occurrence
            val time = if (target.task.timeMode == TimeMode.OPEN_FOR_DAY) null else action.toTime ?: stored.time
            when {
                target.task.anchored -> {
                    RejectReason.ANCHORED
                }

                stored.status !in MOVABLE_BY_HAND || action.toDate < target.now.date -> {
                    RejectReason.NOT_APPLICABLE
                }

                else -> {
                    val before = stored.toDomain()
                    val after = before.movedTo(action.toDate, time).copy(handPlaced = true)
                    val move = moveBy(by.actor, before, after, MoveReasonDto.ByHand, at)
                    MoveRows.insert(by.userId, listOf(move), by.helperId)
                    update(by.userId, after.toDto(stored.id, stored.repeatDate), at)
                }
            }
        }

    /**
     * Postpones one occurrence to another day (spec 003 AC-24, AC-47): the
     * planner places it again by the push rules from tomorrow, on the first
     * day with room or the waiting list. `ANCHORED` for a task that is
     * Anchored now (allowed after an Unanchor earlier in the batch).
     * `NOT_APPLICABLE` for any occurrence that is not Planned: Done, Skipped
     * and Expired ones (AC-47), and also Waiting and Missed ones, which the
     * spec leaves open (#96); a Waiting one is already being placed by the
     * planner. The postpone move is stored as by [by], who
     * asked for it; moves made to make room stay the planner's. For a task
     * that repeats every day it is applied as `MarkSkipped` of that time
     * instead, after the same guards (OQ-15 (b) #96).
     */
    private fun postponeToAnotherDay(
        by: Acting,
        action: Action.PostponeToAnotherDay,
        at: Instant,
    ): RejectReason? =
        withTarget(by.userId, action.taskId, action.repeatDate, at) { target ->
            when {
                target.task.anchored -> {
                    RejectReason.ANCHORED
                }

                target.occurrence.status != OccurrenceStatus.PLANNED -> {
                    RejectReason.NOT_APPLICABLE
                }

                target.task.repeat
                    .toDomain()
                    .coversEveryDay -> {
                    mark(by.userId, action.taskId, action.repeatDate, OccurrenceStatus.SKIPPED, at)
                }

                else -> {
                    // withTarget found the plan settings and stored the occurrence, so both are in the plan.
                    val plan = checkNotNull(runs.load(by.userId, at))
                    val index = plan.occurrences.indexOfFirst { it.id == target.occurrence.id }
                    val occurrence = plan.input.occurrences[index]
                    val result = Planner.postponeToAnotherDay(plan.input, occurrence, plan.input.now)
                    runs.store(by.userId, plan, result, at, askedBy = AskedBy(by))
                    null
                }
            }
        }

    /**
     * Keeps the values changed for one time of a task (spec 003 AC-48),
     * replacing any earlier ones; with every field empty the time is the same
     * as its series again. The task and its other times stay as they are.
     * Allowed for every status (also Done, Skipped and Expired) and for a task
     * that does not repeat. It is not a move, so it also applies to an
     * Anchored task, and nothing moves. An own reminder is only for a task
     * open for the day (spec 004 AC-1, AC-2): `NOT_APPLICABLE` for one on a
     * fixed-time task, and nothing is stored.
     */
    private fun editOccurrence(
        accountId: Long,
        action: Action.EditOccurrence,
        at: Instant,
    ): RejectReason? =
        withTarget(accountId, action.taskId, action.repeatDate, at) { target ->
            if (action.ownReminder != null && target.task.timeMode != TimeMode.OPEN_FOR_DAY) {
                RejectReason.NOT_APPLICABLE
            } else {
                update(accountId, target.occurrence.copy(overrides = action.overrides), at)
            }
        }

    /**
     * Puts an Expired occurrence back in the plan, only this time (#57): the
     * occurrence is marked to ignore its task's Done by date from now on (else
     * the planner would expire it again at once), the task keeps the date, and
     * it goes on the waiting list, from which the re-planning after the batch
     * places it in the nearest free slot.
     */
    private fun replanExpired(
        accountId: Long,
        action: Action.ReplanExpired,
        at: Instant,
    ): RejectReason? =
        withTarget(accountId, action.taskId, action.repeatDate, at) { target ->
            val occurrence = target.occurrence
            when {
                occurrence.status != OccurrenceStatus.EXPIRED -> {
                    RejectReason.NOT_APPLICABLE
                }

                target.task.anchored -> {
                    RejectReason.ANCHORED
                }

                else -> {
                    val since = LocalDateTime(target.now.date, target.now.time)
                    val waiting =
                        occurrence.copy(status = OccurrenceStatus.WAITING, waitingSince = since, ignoresDoneBy = true)
                    update(accountId, waiting, at)
                }
            }
        }

    private companion object {
        const val MINUTES_PER_HOUR = 60
        const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR

        /** Occurrences that can still be marked: not already done, skipped or cancelled. */
        val MARKABLE =
            setOf(
                OccurrenceStatus.PLANNED,
                OccurrenceStatus.WAITING,
                OccurrenceStatus.MISSED,
                OccurrenceStatus.MOVED,
                OccurrenceStatus.EXPIRED,
            )

        /** Occurrences that can be moved by hand; an Expired one goes back through ReplanExpired. */
        val MOVABLE_BY_HAND =
            setOf(OccurrenceStatus.PLANNED, OccurrenceStatus.WAITING, OccurrenceStatus.MISSED, OccurrenceStatus.MOVED)
    }
}

/** Makes an Anchored task an ordinary one; nothing else about it changes. */
private fun unanchor(
    tasks: TaskStore,
    accountId: Long,
    taskId: String,
    at: Instant,
): RejectReason? {
    val task = tasks.getInTransaction(accountId, taskId)
    return when {
        task == null -> RejectReason.TASK_NOT_FOUND
        !task.anchored -> RejectReason.NOT_APPLICABLE
        else -> tasks.replaceInTransaction(accountId, task.copy(anchored = false), at).let { null }
    }
}

/** Who asked for the push [action], kept with its moves so the whole push can be undone. */
private fun pushAskedBy(
    by: Acting,
    action: Action.PushRestOfToday,
): AskedBy = AskedBy(by, PushId(by.resultsId, action.clientActionId))

/** The result of [action]: applied when there is no [reason] to reject it. */
private fun resultOf(
    action: Action,
    reason: RejectReason?,
): ActionResult =
    if (reason == null) {
        ActionResult.Applied(action.clientActionId)
    } else {
        ActionResult.Rejected(action.clientActionId, reason)
    }

/** This occurrence after [change], under the same id and repeat date. */
private fun OccurrenceDto.changed(change: Occurrence.() -> Occurrence): OccurrenceDto {
    val after = toDomain().change()
    return after.toDto(id, repeatDate)
}

/** Stores [occurrence]; null, as the action is applied. */
private fun update(
    accountId: Long,
    occurrence: OccurrenceDto,
    at: Instant,
): RejectReason? {
    OccurrenceRows.update(accountId, occurrence, at)
    return null
}
