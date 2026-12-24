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

    const val SETUP_GIVE = "helpers-setup-give"
    const val SETUP_DONE = "helpers-setup-done"
    const val PAUSE = "helpers-pause"
    const val RESUME = "helpers-resume"
    const val ASK_FIRST = "helpers-ask-first"

    /** The section on the Helpers page only; the cards in it are also in Today. */
    const val PROPOSALS = "helpers-proposals"
    const val PROPOSAL_ANSWERED = "helpers-proposal-answered"
    const val REMOVE = "helpers-remove"
    const val REMOVE_DIALOG = "helpers-remove-dialog"
    const val REMOVE_CONFIRM = "helpers-remove-confirm"
    const val REMOVE_CANCEL = "helpers-remove-cancel"

    fun ended(id: Long) = "helpers-ended-$id"

    fun endedOk(id: Long) = "helpers-ended-ok-$id"

    fun proposal(id: Long) = "helpers-proposal-$id"

    fun proposalApprove(id: Long) = "helpers-proposal-approve-$id"

    fun proposalDecline(id: Long) = "helpers-proposal-decline-$id"

    fun proposalProblem(id: Long) = "helpers-proposal-problem-$id"

    fun preset(preset: PermissionPreset) = "helpers-preset-$preset"

    fun permission(permission: Permission) = "helpers-permission-$permission"
}
