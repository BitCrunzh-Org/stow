package app.stow.ui.text

import app.stow.api.AppViewDto
import app.stow.api.RejectReason
import app.stow.client.views.ExpiredReasonKind
import app.stow.client.views.MoveReasonKey
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.planner.LoadLevel
import app.stow.ui.resources.Res
import app.stow.ui.resources.expired_done_by_passed
import app.stow.ui.resources.expired_filter_done_by_passed
import app.stow.ui.resources.expired_filter_near_next_repeat
import app.stow.ui.resources.expired_filter_next_repeat_arrived
import app.stow.ui.resources.expired_near_next_repeat
import app.stow.ui.resources.expired_next_repeat_arrived
import app.stow.ui.resources.load_full
import app.stow.ui.resources.load_over
import app.stow.ui.resources.load_room_left
import app.stow.ui.resources.move_automatic
import app.stow.ui.resources.move_by_hand
import app.stow.ui.resources.move_done_by_passed
import app.stow.ui.resources.move_made_room_for
import app.stow.ui.resources.move_near_next_repeat
import app.stow.ui.resources.move_next_repeat_arrived
import app.stow.ui.resources.move_postponed
import app.stow.ui.resources.move_push
import app.stow.ui.resources.move_undo
import app.stow.ui.resources.notice_anchored
import app.stow.ui.resources.notice_not_allowed
import app.stow.ui.resources.notice_not_applicable
import app.stow.ui.resources.notice_task_not_found
import app.stow.ui.resources.notice_too_late
import app.stow.ui.resources.priority_high
import app.stow.ui.resources.priority_low
import app.stow.ui.resources.priority_normal
import app.stow.ui.resources.settings_problem_no_days
import app.stow.ui.resources.settings_problem_pause_ends_before_start
import app.stow.ui.resources.settings_problem_title_too_long
import app.stow.ui.resources.setup_problem_end_not_after_start
import app.stow.ui.resources.task_type_appointment
import app.stow.ui.resources.task_type_birthday
import app.stow.ui.resources.task_type_daily_care
import app.stow.ui.resources.task_type_household
import app.stow.ui.resources.task_type_other
import app.stow.ui.resources.view_next
import app.stow.ui.resources.view_today
import app.stow.ui.resources.view_week
import app.stow.ui.settings.PlanSettingsProblem
import org.jetbrains.compose.resources.StringResource

/** The notice for a change the server refused (AC-16); the task title is `%1$s`. */
fun RejectReason.noticeWords(): StringResource =
    when (this) {
        RejectReason.TASK_NOT_FOUND -> Res.string.notice_task_not_found
        RejectReason.ANCHORED -> Res.string.notice_anchored
        RejectReason.TOO_LATE -> Res.string.notice_too_late
        RejectReason.NOT_APPLICABLE -> Res.string.notice_not_applicable
        RejectReason.NOT_ALLOWED -> Res.string.notice_not_allowed
    }

/** A day's load in plain words (AC-42): room left, full or over. */
fun LoadLevel.plainWords(): StringResource =
    when (this) {
        LoadLevel.ROOM_LEFT -> Res.string.load_room_left
        LoadLevel.FULL -> Res.string.load_full
        LoadLevel.OVER -> Res.string.load_over
    }

/** Why a task moved (AC-38, AC-42): the task room was made for is `%1$s`, the next date `%2$s`. */
fun MoveReasonKey.plainWords(): StringResource =
    when (this) {
        MoveReasonKey.AUTOMATIC -> Res.string.move_automatic
        MoveReasonKey.PUSH -> Res.string.move_push
        MoveReasonKey.BY_HAND -> Res.string.move_by_hand
        MoveReasonKey.UNDO -> Res.string.move_undo
        MoveReasonKey.NEXT_REPEAT_ARRIVED -> Res.string.move_next_repeat_arrived
        MoveReasonKey.DONE_BY_PASSED -> Res.string.move_done_by_passed
        MoveReasonKey.NEAR_NEXT_REPEAT -> Res.string.move_near_next_repeat
        MoveReasonKey.POSTPONED -> Res.string.move_postponed
        MoveReasonKey.MADE_ROOM_FOR -> Res.string.move_made_room_for
    }

/** Why a task is on the expired list (AC-33, AC-42); the next date is `%1$s`. */
fun ExpiredReasonKind.plainWords(): StringResource =
    when (this) {
        ExpiredReasonKind.DONE_BY_PASSED -> Res.string.expired_done_by_passed
        ExpiredReasonKind.NEAR_NEXT_REPEAT -> Res.string.expired_near_next_repeat
        ExpiredReasonKind.NEXT_REPEAT_ARRIVED -> Res.string.expired_next_repeat_arrived
    }

/** A reason as a filter on the expired list (AC-33), without dates. */
fun ExpiredReasonKind.filterWords(): StringResource =
    when (this) {
        ExpiredReasonKind.DONE_BY_PASSED -> Res.string.expired_filter_done_by_passed
        ExpiredReasonKind.NEAR_NEXT_REPEAT -> Res.string.expired_filter_near_next_repeat
        ExpiredReasonKind.NEXT_REPEAT_ARRIVED -> Res.string.expired_filter_next_repeat_arrived
    }

/** A task type in plain words (Tasks "Task types"). */
fun TaskType.plainWords(): StringResource =
    when (this) {
        TaskType.DAILY_CARE -> Res.string.task_type_daily_care
        TaskType.APPOINTMENT -> Res.string.task_type_appointment
        TaskType.HOUSEHOLD -> Res.string.task_type_household
        TaskType.BIRTHDAY -> Res.string.task_type_birthday
        TaskType.OTHER -> Res.string.task_type_other
    }

/** A priority in plain words (Tasks "Task fields"). */
fun Priority.plainWords(): StringResource =
    when (this) {
        Priority.LOW -> Res.string.priority_low
        Priority.NORMAL -> Res.string.priority_normal
        Priority.HIGH -> Res.string.priority_high
    }

/** The view's name in the bottom bar (AC-21). */
fun AppViewDto.label(): StringResource =
    when (this) {
        AppViewDto.NEXT -> Res.string.view_next
        AppViewDto.TODAY -> Res.string.view_today
        AppViewDto.WEEK -> Res.string.view_week
    }

/** Why a plan-settings change was not sent (AC-41, AC-42). */
fun PlanSettingsProblem.plainWords(): StringResource =
    when (this) {
        PlanSettingsProblem.NO_DAYS -> Res.string.settings_problem_no_days
        PlanSettingsProblem.END_NOT_AFTER_START -> Res.string.setup_problem_end_not_after_start
        PlanSettingsProblem.TITLE_TOO_LONG -> Res.string.settings_problem_title_too_long
        PlanSettingsProblem.PAUSE_ENDS_BEFORE_START -> Res.string.settings_problem_pause_ends_before_start
    }
