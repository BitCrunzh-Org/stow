package app.stow.ui.helper

import app.stow.api.AppViewDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperTaskList
import app.stow.domain.CheckInAnswer
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.helper.Permission
import kotlinx.datetime.LocalDate

/** Test tags of the helper web app's own screens; never shown to the user. */
@Suppress("TooManyFunctions") // One for each kind of item on the pages.
object HelperTags {
    const val NICKNAME = "helper-nickname"
    const val SIGN_OUT = "helper-sign-out"
    const val PROBLEM = "helper-problem"
    const val RETRY = "helper-retry"

    const val PAGE = "helper-page"
    const val TITLE = "helper-title"
    const val USER = "helper-user"
    const val HEADING = "helper-heading"
    const val STATE = "helper-state"

    const val VIEW_ABOUT = "helper-view-about"

    /** The frame around the user's screen, with its edge. */
    const val VIEW_FRAME = "helper-view-frame"

    const val DAY = "helper-chosen-day"
    const val BUSY = "helper-busy"
    const val LEGEND = "helper-legend"
    const val DETAILS = "helper-details"
    const val DETAILS_CLOSE = "helper-details-close"
    const val HISTORY = "helper-history"
    const val SUBTASKS_READ_ONLY = "helper-subtasks-read-only"

    const val FILTER_CLEAR = "helper-filter-clear"
    const val TASKS_NONE = "helper-tasks-none"

    const val ATTENTION_NONE = "helper-attention-none"
    const val ATTENTION_NOT_ALLOWED = "helper-attention-not-allowed"

    const val SMALLER = "helper-smaller"
    const val SMALLER_SAVE = "helper-smaller-save"
    const val SMALLER_CANCEL = "helper-smaller-cancel"

    const val STATS_LAST_7 = "helper-stats-last-7"
    const val STATS_LAST_30 = "helper-stats-last-30"
    const val STATS_DATES = "helper-stats-dates"
    const val STATS_DAYS = "helper-stats-days"
    const val STATS_ABOUT = "helper-stats-about"
    const val STATS_OVERALL = "helper-stats-overall"
    const val STATS_NONE = "helper-stats-none"
    const val STATS_NOT_ALLOWED = "helper-stats-not-allowed"

    const val FORM_ASK_FIRST = "helper-form-ask-first"
    const val PROPOSED = "helper-proposed"
    const val PROPOSALS = "helper-proposals"

    const val TASK_ADD = "helper-task-add"
    const val TASK_EDIT = "helper-task-edit"
    const val TASK_DELETE = "helper-task-delete"
    const val DELETE_DIALOG = "helper-delete-dialog"
    const val DELETE_CONFIRM = "helper-delete-confirm"
    const val DELETE_CANCEL = "helper-delete-cancel"
    const val SEND_PROBLEM = "helper-send-problem"
    const val SEND_PROBLEM_OK = "helper-send-problem-ok"

    const val TASK_MOVE = "helper-task-move"
    const val TASK_DONE = "helper-task-done"
    const val TASK_SKIP = "helper-task-skip"
    const val BUTTON_ICON = "helper-button-icon"
    const val SKIP_DIALOG = "helper-skip-dialog"
    const val SKIP_CONFIRM = "helper-skip-confirm"
    const val SKIP_CANCEL = "helper-skip-cancel"
    const val UNDO_MOVE_DIALOG = "helper-undo-move-dialog"
    const val UNDO_MOVE_CONFIRM = "helper-undo-move-confirm"
    const val UNDO_MOVE_CANCEL = "helper-undo-move-cancel"
    const val MOVE_DIALOG = "helper-move-dialog"
    const val MOVE_OTHER_DAY = "helper-move-other-day"
    const val MOVE_TIME = "helper-move-time"
    const val MOVE_FULL = "helper-move-full"
    const val MOVE_SUGGESTED = "helper-move-suggested"
    const val MOVE_CONFIRM = "helper-move-confirm"
    const val MOVE_CANCEL = "helper-move-cancel"
    const val MARK_NOTE = "helper-mark-note"
    const val MARK_UNDO = "helper-mark-undo"
    const val PUSH = "helper-push"
    const val PUSH_DIALOG = "helper-push-dialog"
    const val PUSH_CONFIRM = "helper-push-confirm"
    const val PUSH_CANCEL = "helper-push-cancel"
    const val PUSH_NOTE = "helper-push-note"
    const val PUSH_UNDO = "helper-push-undo"

    const val SETTINGS_OPEN = "helper-settings-open"
    const val SETTINGS = "helper-settings"
    const val SETTINGS_BACK = "helper-settings-back"
    const val SETTINGS_SAVE = "helper-settings-save"
    const val SETTINGS_SAVED = "helper-settings-saved"
    const val SETTINGS_GONE = "helper-settings-gone"
    const val BUSY_LOCKED = "helper-busy-locked"

    const val INVITE_SIGN_IN = "helper-invite-sign-in"
    const val INVITE_CODE = "helper-invite-code"
    const val INVITE_SEND = "helper-invite-send"
    const val INVITE_ACCEPT = "helper-invite-accept"
    const val INVITE_OTHERS = "helper-invite-others"
    const val INVITE_CLOSE = "helper-invite-close"
    const val ASK_SEND = "helper-ask-send"
    const val ASK_BACK = "helper-ask-back"

    const val PERMISSIONS = "helper-permissions"
    const val ALERT_SETTINGS = "helper-alert-settings"
    const val ALERT_EMAIL = "helper-alert-email"
    const val ALERT_BROWSER = "helper-alert-browser"
    const val ALERT_ALLOW = "helper-alert-allow"
    const val ALERT_AT_ONCE = "helper-alert-at-once"
    const val ALERT_DAILY = "helper-alert-daily"
    const val ALERT_QUIET_START = "helper-alert-quiet-start"
    const val ALERT_QUIET_END = "helper-alert-quiet-end"
    const val ASKED = "helper-asked"
    const val SETUP = "helper-setup"
    const val ASK_MORE = "helper-ask-more"
    const val LEAVE = "helper-leave"
    const val LEAVE_DIALOG = "helper-leave-dialog"
    const val LEAVE_CONFIRM = "helper-leave-confirm"
    const val LEAVE_CANCEL = "helper-leave-cancel"
    const val CHANGED_ADDED = "helper-changed-added"
    const val CHANGED_REMOVED = "helper-changed-removed"
    const val CHANGED_OK = "helper-changed-ok"

    fun area(area: HelperArea) = "helper-area-$area"

    fun view(view: AppViewDto) = "helper-view-$view"

    internal fun layout(layout: ViewLayout) = "helper-view-layout-$layout"

    fun day(date: LocalDate) = "helper-day-$date"

    fun task(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-task-$taskId-$repeatDate"

    /** The round tick on the card of a task in Plan. */
    fun rowDone(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-row-done-$taskId-$repeatDate"

    /** Move on the card of a task in Plan. */
    fun rowMove(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-row-move-$taskId-$repeatDate"

    fun taskList(list: HelperTaskList) = "helper-task-list-$list"

    fun filterType(type: TaskType) = "helper-filter-type-$type"

    fun filterPriority(priority: Priority) = "helper-filter-priority-$priority"

    fun listed(taskId: String) = "helper-listed-$taskId"

    fun waiting(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-waiting-$taskId-$repeatDate"

    fun expired(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-expired-$taskId-$repeatDate"

    fun proposal(id: Long) = "helper-proposal-$id"

    fun alert(id: Long) = "helper-alert-$id"

    fun attentionWaiting(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-attention-waiting-$taskId-$repeatDate"

    fun attentionSliding(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-attention-sliding-$taskId-$repeatDate"

    /** The button that marks the [row] with that tag as Handled. */
    fun handled(row: String) = "$row-handled"

    /** The button that gives [answer] to the question in the [row] with that tag. */
    fun answer(
        row: String,
        answer: CheckInAnswer,
    ) = "$row-answer-$answer"

    fun statsWeek(monday: LocalDate) = "helper-stats-week-$monday"

    fun statsType(type: TaskType) = "helper-stats-type-$type"

    fun statsTask(taskId: String) = "helper-stats-task-$taskId"

    fun undoMove(id: Long) = "helper-undo-move-$id"

    fun moveDay(date: LocalDate) = "helper-move-day-$date"

    fun move(id: Long) = "helper-move-$id"

    fun permission(permission: Permission) = "helper-permission-$permission"

    fun ended(id: Long) = "helper-ended-$id"

    fun endedOk(id: Long) = "helper-ended-ok-$id"
}
