package app.stow.ui.helper

import app.stow.client.helper.HelperArea
import app.stow.domain.helper.Permission
import kotlinx.datetime.LocalDate

/** Test tags of the helper web app's own screens; never shown to the user. */
object HelperTags {
    const val NICKNAME = "helper-nickname"
    const val SIGN_OUT = "helper-sign-out"
    const val PROBLEM = "helper-problem"
    const val RETRY = "helper-retry"

    const val PAGE = "helper-page"
    const val TITLE = "helper-title"
    const val USER = "helper-user"
    const val HEADING = "helper-heading"
    const val COMING = "helper-coming"
    const val STATE = "helper-state"

    const val DAY = "helper-chosen-day"
    const val BUSY = "helper-busy"
    const val LEGEND = "helper-legend"
    const val DETAILS = "helper-details"
    const val DETAILS_CLOSE = "helper-details-close"
    const val HISTORY = "helper-history"

    const val INVITE_SIGN_IN = "helper-invite-sign-in"
    const val INVITE_CODE = "helper-invite-code"
    const val INVITE_SEND = "helper-invite-send"
    const val INVITE_ACCEPT = "helper-invite-accept"
    const val INVITE_OTHERS = "helper-invite-others"
    const val INVITE_CLOSE = "helper-invite-close"
    const val ASK_SEND = "helper-ask-send"
    const val ASK_BACK = "helper-ask-back"

    const val PERMISSIONS = "helper-permissions"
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

    fun day(date: LocalDate) = "helper-day-$date"

    fun task(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-task-$taskId-$repeatDate"

    fun move(id: Long) = "helper-move-$id"

    fun permission(permission: Permission) = "helper-permission-$permission"

    fun ended(id: Long) = "helper-ended-$id"

    fun endedOk(id: Long) = "helper-ended-ok-$id"
}
