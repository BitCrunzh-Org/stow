package app.stow.client.store

import app.stow.api.Action

/**
 * The kind of a queued [Action], one entry per `Action` type. A notice keeps
 * it (AC-16), so the app can word the notice also for an action without a
 * task (spec question OQ-14, issue #91, suggested default).
 */
enum class ActionKind {
    ADD_TASK,
    EDIT_TASK,
    DELETE_TASK,
    MARK_DONE,
    MARK_SKIPPED,
    POSTPONE_REMINDER,
    MOVE_BY_HAND,
    UNANCHOR,
    PUSH_REST_OF_TODAY,
    UNDO_MOVES,
    REPLAN_EXPIRED,
    UPDATE_PLAN_SETTINGS,
    POSTPONE_TO_ANOTHER_DAY,
    EDIT_OCCURRENCE,
    UPDATE_VIEW_SETTINGS,
    UPDATE_REMINDER_SETTINGS,
    ANSWER_CHECK_IN,
    MARK_SUBTASK,
    UNMARK_DONE,
}

/** The [ActionKind] of this action. */
val Action.kind: ActionKind
    get() =
        when (this) {
            is Action.AddTask -> ActionKind.ADD_TASK
            is Action.EditTask -> ActionKind.EDIT_TASK
            is Action.DeleteTask -> ActionKind.DELETE_TASK
            is Action.MarkDone -> ActionKind.MARK_DONE
            is Action.UnmarkDone -> ActionKind.UNMARK_DONE
            is Action.MarkSkipped -> ActionKind.MARK_SKIPPED
            is Action.PostponeReminder -> ActionKind.POSTPONE_REMINDER
            is Action.MoveByHand -> ActionKind.MOVE_BY_HAND
            is Action.Unanchor -> ActionKind.UNANCHOR
            is Action.PushRestOfToday -> ActionKind.PUSH_REST_OF_TODAY
            is Action.UndoMoves -> ActionKind.UNDO_MOVES
            is Action.ReplanExpired -> ActionKind.REPLAN_EXPIRED
            is Action.UpdatePlanSettings -> ActionKind.UPDATE_PLAN_SETTINGS
            is Action.PostponeToAnotherDay -> ActionKind.POSTPONE_TO_ANOTHER_DAY
            is Action.EditOccurrence -> ActionKind.EDIT_OCCURRENCE
            is Action.UpdateViewSettings -> ActionKind.UPDATE_VIEW_SETTINGS
            is Action.UpdateReminderSettings -> ActionKind.UPDATE_REMINDER_SETTINGS
            is Action.AnswerCheckIn -> ActionKind.ANSWER_CHECK_IN
            is Action.MarkSubtask -> ActionKind.MARK_SUBTASK
        }
