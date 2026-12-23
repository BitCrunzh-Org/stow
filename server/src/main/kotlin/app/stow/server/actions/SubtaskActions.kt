package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.OccurrenceDto
import app.stow.api.RejectReason
import app.stow.domain.OccurrenceStatus
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.SubtaskChange
import app.stow.server.store.SubtaskDoneRows
import app.stow.server.store.SubtaskHistoryEntry
import app.stow.server.store.SubtaskRows
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.time.Instant

/**
 * `MarkSubtask` (spec 006 AC-3, AC-3a, AC-4): sets or clears one subtask's
 * done mark for one occurrence and never touches the main task's status.
 * Every function must run inside the caller's transaction, after the account
 * row is locked. A refused tick changes nothing; a tick that leaves the mark
 * as it was is applied and records nothing.
 */
internal class SubtaskActions {
    /** The result of `MarkSubtask` by [actor] on [accountId]'s tasks, or null for any other action. */
    fun applyInTransaction(
        accountId: Long,
        actor: ActorDto,
        action: Action,
        at: Instant,
    ): ActionResult? = (action as? Action.MarkSubtask)?.let { mark(accountId, actor, it, at) }

    private fun mark(
        accountId: Long,
        actor: ActorDto,
        action: Action.MarkSubtask,
        at: Instant,
    ): ActionResult {
        check(mayTick(actor)) { "Only the account's own user can tick its subtasks yet" }
        val occurrence =
            tickable(accountId, action, at)
                ?: return ActionResult.Rejected(action.clientActionId, RejectReason.NOT_APPLICABLE)
        val change = if (action.done) SubtaskChange.TICKED else SubtaskChange.UNTICKED
        SubtaskDoneRows.mark(
            accountId,
            occurrence,
            SubtaskHistoryEntry(action.subtaskId, change, actor, occurrence.repeatDate, at),
        )
        return ActionResult.Applied(action.clientActionId)
    }

    /**
     * Who may tick (AC-3a), checked before anything about the task is read.
     * Every action here comes from the account's own session, and the user
     * may always tick their own subtasks. Slice 005 adds the helper's check
     * against the permission model in `shared/domain` here (a helper ticks
     * only where they may mark the main task done, never on a private task),
     * so it stays the one place that decides.
     */
    private fun mayTick(actor: ActorDto): Boolean = actor == ActorDto.USER

    /**
     * The occurrence [action] ticks, or null when it may not be ticked: the
     * account has no such task (deleted, or another account's), the task has
     * no such subtask, there is no such occurrence, or it is not Planned and
     * not Missed within the late-marking limit. All give the same refusal,
     * so the answer never tells whether another account has the task.
     */
    private fun tickable(
        accountId: Long,
        action: Action.MarkSubtask,
        at: Instant,
    ): OccurrenceDto? {
        val hasSubtask = SubtaskRows.ofTask(accountId, action.taskId).any { it.id == action.subtaskId }
        val occurrence = if (hasSubtask) OccurrenceRows.find(accountId, action.taskId, action.repeatDate) else null
        return occurrence?.takeIf {
            when (it.status) {
                OccurrenceStatus.PLANNED -> true
                OccurrenceStatus.MISSED -> isWithinLateMarking(accountId, it, at)
                else -> false
            }
        }
    }

    /** Whether a Missed [occurrence] is on or after the oldest day it can still be marked, as for `MarkDone`. */
    private fun isWithinLateMarking(
        accountId: Long,
        occurrence: OccurrenceDto,
        at: Instant,
    ): Boolean {
        val settings = PlanSettingsRows.get(accountId) ?: return false
        val oldest = nowIn(settings, at).date.minus(settings.lateMarkingDays, DateTimeUnit.DAY)
        return occurrence.date >= oldest
    }
}
