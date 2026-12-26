package app.stow.ui.settings

import app.stow.api.AppViewDto

/** Test tags of the settings; never shown to the user. */
object SettingsTags {
    const val TITLE = "settings-title"
    const val CLOSE = "settings-close"
    const val PREVIEW = "settings-preview"
    const val CALENDAR = "settings-calendar"
    const val SUBTASK_PROGRESS = "settings-subtask-progress"

    /** The choice of [view] as the start view. */
    fun startView(view: AppViewDto): String = "settings-start-view-$view"

    /** The Show switch of [view]. */
    fun shown(view: AppViewDto): String = "settings-shown-$view"

    /** The choice of [view] as the view whose details are listed. */
    fun detailsOf(view: AppViewDto): String = "settings-details-of-$view"

    /** The switch of [detail] in [view]. */
    fun detail(
        view: AppViewDto,
        detail: ViewDetail,
    ): String = "settings-detail-$view-$detail"

    // Plan settings (T-28)

    /** The sentence with the rule of the chosen option for missed tasks (T-46). */
    const val MISSED_RULE = "settings-missed-rule"

    /** The wait; not there when missed tasks wait for the end of the day. */
    const val GRACE = "settings-grace"
    const val LOOK_AHEAD = "settings-look-ahead"
    const val CANCEL_NEAR = "settings-cancel-near"
    const val ASK_AFTER = "settings-ask-after"
    const val LATE_MARKING = "settings-late-marking"
    const val AUTO_MOVE = "settings-auto-move"
    const val CANCEL_NEAR_ON = "settings-cancel-near-on"
    const val TIME_ZONE = "settings-time-zone"
    const val BUSY_ADD = "settings-busy-add"
    const val BUSY_TITLE = "settings-busy-title"
    const val BUSY_PRIVATE = "settings-busy-private"
    const val BUSY_START = "settings-busy-start"
    const val BUSY_END = "settings-busy-end"
    const val BUSY_ENERGY = "settings-busy-energy"
    const val BUSY_REST = "settings-busy-rest"
    const val BUSY_ADD_PAUSE = "settings-busy-add-pause"
    const val BUSY_SAVE = "settings-busy-save"
    const val BUSY_CANCEL = "settings-busy-cancel"
    const val BUSY_REMOVE = "settings-busy-remove"
    const val PROBLEM = "settings-problem"

    // Account (T-28)

    const val ACCOUNT_EMAIL = "settings-account-email"
    const val ACCOUNT_NICKNAME = "settings-account-nickname"
    const val ACCOUNT_SAVE = "settings-account-save"
    const val SIGN_OUT = "settings-sign-out"

    // Reminders (spec 004 T-12)

    const val BUNDLE_TIME = "settings-bundle-time"
    const val SHOW_TITLES = "settings-show-titles"
    const val ANCHORED_FOCUS = "settings-anchored-focus"
    const val OPEN_TASK_REMINDERS = "settings-open-task-reminders"

    /** The AC-10 note that reminders may come a little late. */
    const val INEXACT_ALARMS = "settings-inexact-alarms"

    // About (T-39)

    /** The "Om Stow" line with the pictogram credit. */
    const val ABOUT = "settings-about"
}
