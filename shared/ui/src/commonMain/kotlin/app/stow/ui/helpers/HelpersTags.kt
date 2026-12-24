package app.stow.ui.helpers

import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset

/** Test tags of the phone's Helpers page; never shown to the user. */
object HelpersTags {
    const val PROBLEM = "helpers-problem"
    const val RETRY = "helpers-retry"
    const val INVITE = "helpers-invite"

    const val MAKE = "helpers-make"
    const val BACK = "helpers-back"

    const val LINK = "helpers-link"
    const val SHARE = "helpers-share"
    const val COPY = "helpers-copy"
    const val CODE = "helpers-code"
    const val UNTIL = "helpers-until"
    const val NEW_INVITATION = "helpers-new-invitation"
    const val CANCEL = "helpers-cancel"

    const val HELPER = "helpers-helper"
    const val STATE = "helpers-state"
    const val ASKED_MORE = "helpers-asked-more"
    const val ASKED_LESS = "helpers-asked-less"
    const val APPROVE = "helpers-approve"
    const val ADJUST = "helpers-adjust"
    const val ADJUST_SEND = "helpers-adjust-send"
    const val DECLINE = "helpers-decline"

    fun preset(preset: PermissionPreset) = "helpers-preset-$preset"

    fun permission(permission: Permission) = "helpers-permission-$permission"
}
