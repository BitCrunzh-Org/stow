package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.ServerCopy
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus

/**
 * The plan the views show: the server copy with the still-unsent actions
 * applied on top (AC-13, AC-16). [viewSettings] (spec 003 AC-49) are the
 * copy's with the last unsent `UpdateViewSettings` on top; null when neither
 * has any, and the views use the defaults then (T-11).
 */
data class ShownPlan(
    val tasks: List<TaskDto>,
    val occurrences: List<OccurrenceDto>,
    val moves: List<MoveDto>,
    val settings: PlanSettingsDto?,
    val viewSettings: ViewSettingsDto? = null,
)

/**
 * Local apply (plan 003 "sync/LocalApply.kt"): pure and deterministic.
 *
 * The unsent actions are applied to the server copy in the order they were
 * made, by the same rules the server uses. An action that no longer applies
 * (the server would reject it) is left out, and the actions after it still
 * apply (AC-16). The phone never re-plans on its own (AC-18): the only
 * planner runs here are the push, the postpone to another day and the undo
 * of moves the user asked for.
 * Moves are shown as the server stored them; local changes add none, as only
 * the server gives moves the ids Undo needs.
 */
object LocalApply {
    /** The shown plan for [copy] with [unsent] on top; [now] is the local date and time in the plan's time zone. */
    fun shownPlan(
        copy: ServerCopy,
        unsent: List<Action>,
        now: Now,
    ): ShownPlan {
        val start = ShownPlan(copy.tasks, copy.occurrences, copy.moves, copy.settings, copy.viewSettings)
        return unsent.fold(start) { plan, action -> plan.applied(action, now) ?: plan }
    }
}

/** [this] plan with [action] applied, or null when the action does not apply to it. */
private fun ShownPlan.applied(
    action: Action,
    now: Now,
): ShownPlan? =
    when (action) {
        is Action.AddTask -> addTask(action.task, now)

        is Action.EditTask -> editTask(action.task, now)

        is Action.DeleteTask -> deleteTask(action.taskId)

        is Action.Unanchor -> unanchor(action.taskId)

        is Action.PushRestOfToday -> push(action.date, now)

        is Action.UndoMoves -> undo(action.moveIds, now)

        is Action.UpdatePlanSettings -> copy(settings = action.settings)

        is Action.UpdateViewSettings -> copy(viewSettings = action.settings)

        // Reminder settings are not part of the shown plan yet (slice 004 T-4).
        is Action.UpdateReminderSettings -> this

        // Check-in answers are not part of the shown plan yet (slice 004 T-4).
        is Action.AnswerCheckIn -> this

        is Action.MarkDone,
        is Action.MarkSkipped,
        is Action.PostponeReminder,
        is Action.MoveByHand,
        is Action.ReplanExpired,
        is Action.PostponeToAnotherDay,
        is Action.EditOccurrence,
        -> appliedToOccurrence(action, now)
    }

/** [this] plan with [action], one that names a single occurrence, applied; null when it does not apply. */
private fun ShownPlan.appliedToOccurrence(
    action: Action,
    now: Now,
): ShownPlan? =
    when (action) {
        is Action.MarkDone -> mark(action.taskId, action.repeatDate, OccurrenceStatus.DONE, now)
        is Action.MarkSkipped -> mark(action.taskId, action.repeatDate, OccurrenceStatus.SKIPPED, now)
        is Action.PostponeReminder -> postpone(action, now)
        is Action.MoveByHand -> moveByHand(action, now)
        is Action.ReplanExpired -> replanExpired(action, now)
        is Action.PostponeToAnotherDay -> postponeToAnotherDay(action, now)
        is Action.EditOccurrence -> editOccurrence(action)
        else -> null
    }
