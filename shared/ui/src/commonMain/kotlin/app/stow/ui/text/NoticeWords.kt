package app.stow.ui.text

import app.stow.client.store.ActionKind
import app.stow.ui.resources.Res
import app.stow.ui.resources.notice_add_task
import app.stow.ui.resources.notice_answer_check_in
import app.stow.ui.resources.notice_delete_task
import app.stow.ui.resources.notice_edit_occurrence
import app.stow.ui.resources.notice_edit_task
import app.stow.ui.resources.notice_mark_done
import app.stow.ui.resources.notice_mark_skipped
import app.stow.ui.resources.notice_mark_subtask
import app.stow.ui.resources.notice_move_by_hand
import app.stow.ui.resources.notice_postpone_reminder
import app.stow.ui.resources.notice_postpone_to_another_day
import app.stow.ui.resources.notice_push_rest_of_today
import app.stow.ui.resources.notice_replan_expired
import app.stow.ui.resources.notice_unanchor
import app.stow.ui.resources.notice_undo_moves
import app.stow.ui.resources.notice_unmark_done
import app.stow.ui.resources.notice_update_plan_settings
import app.stow.ui.resources.notice_update_reminder_settings
import app.stow.ui.resources.notice_update_view_settings
import org.jetbrains.compose.resources.StringResource

// A map rather than one `when`: eighteen branches are over detekt's complexity
// limit. PlainWordsTest checks that every kind has its words.
private val wordsWithoutTask: Map<ActionKind, StringResource> =
    mapOf(
        ActionKind.ADD_TASK to Res.string.notice_add_task,
        ActionKind.EDIT_TASK to Res.string.notice_edit_task,
        ActionKind.DELETE_TASK to Res.string.notice_delete_task,
        ActionKind.MARK_DONE to Res.string.notice_mark_done,
        ActionKind.UNMARK_DONE to Res.string.notice_unmark_done,
        ActionKind.MARK_SKIPPED to Res.string.notice_mark_skipped,
        ActionKind.POSTPONE_REMINDER to Res.string.notice_postpone_reminder,
        ActionKind.MOVE_BY_HAND to Res.string.notice_move_by_hand,
        ActionKind.UNANCHOR to Res.string.notice_unanchor,
        ActionKind.PUSH_REST_OF_TODAY to Res.string.notice_push_rest_of_today,
        ActionKind.UNDO_MOVES to Res.string.notice_undo_moves,
        ActionKind.REPLAN_EXPIRED to Res.string.notice_replan_expired,
        ActionKind.UPDATE_PLAN_SETTINGS to Res.string.notice_update_plan_settings,
        ActionKind.POSTPONE_TO_ANOTHER_DAY to Res.string.notice_postpone_to_another_day,
        ActionKind.EDIT_OCCURRENCE to Res.string.notice_edit_occurrence,
        ActionKind.UPDATE_VIEW_SETTINGS to Res.string.notice_update_view_settings,
        ActionKind.UPDATE_REMINDER_SETTINGS to Res.string.notice_update_reminder_settings,
        ActionKind.ANSWER_CHECK_IN to Res.string.notice_answer_check_in,
        ActionKind.MARK_SUBTASK to Res.string.notice_mark_subtask,
    )

/**
 * The notice for a refused change that names no task (AC-16, OQ-14 #91
 * item 4), worded for its kind of change.
 */
fun ActionKind.noticeWordsWithoutTask(): StringResource = wordsWithoutTask.getValue(this)
