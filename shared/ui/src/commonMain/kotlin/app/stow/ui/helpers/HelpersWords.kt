// The words of the phone's Helpers page that are not written where they are shown (slice 005 AC-6, AC-15).
@file:Suppress("ktlint:standard:filename")

package app.stow.ui.helpers

import app.stow.client.helpers.HelpersProblem
import app.stow.client.helpers.ProposalProblem
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_may_add_tasks
import app.stow.ui.resources.helper_may_answer_sliding
import app.stow.ui.resources.helper_may_edit_all
import app.stow.ui.resources.helper_may_get_alerts
import app.stow.ui.resources.helper_may_mark
import app.stow.ui.resources.helper_may_move_tasks
import app.stow.ui.resources.helper_may_see_history
import app.stow.ui.resources.helpers_may_change_capacity
import app.stow.ui.resources.helpers_may_change_settings
import app.stow.ui.resources.helpers_may_edit_added
import app.stow.ui.resources.helpers_may_push_day
import app.stow.ui.resources.helpers_may_see_plan
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.helpers_out_of_date
import app.stow.ui.resources.helpers_preset_co_planner
import app.stow.ui.resources.helpers_preset_full_support
import app.stow.ui.resources.helpers_preset_see_only
import app.stow.ui.resources.helpers_preset_support
import app.stow.ui.resources.helpers_proposal_not_added
import org.jetbrains.compose.resources.StringResource

/** What a helper can do with this permission, said to the user. The web says it to the helper. */
internal fun Permission.userWords(): StringResource =
    when (this) {
        Permission.SEE_PLAN -> Res.string.helpers_may_see_plan
        Permission.SEE_HISTORY -> Res.string.helper_may_see_history
        Permission.GET_ALERTS -> Res.string.helper_may_get_alerts
        Permission.ADD_TASKS -> Res.string.helper_may_add_tasks
        Permission.EDIT_ADDED -> Res.string.helpers_may_edit_added
        Permission.EDIT_ALL -> Res.string.helper_may_edit_all
        Permission.MOVE_TASKS -> Res.string.helper_may_move_tasks
        Permission.ANSWER_SLIDING -> Res.string.helper_may_answer_sliding
        Permission.MARK -> Res.string.helper_may_mark
        Permission.CHANGE_CAPACITY -> Res.string.helpers_may_change_capacity
        Permission.CHANGE_SETTINGS -> Res.string.helpers_may_change_settings
        Permission.PUSH_DAY -> Res.string.helpers_may_push_day
    }

internal fun PermissionPreset.words(): StringResource =
    when (this) {
        PermissionPreset.SEE_ONLY -> Res.string.helpers_preset_see_only
        PermissionPreset.SUPPORT -> Res.string.helpers_preset_support
        PermissionPreset.CO_PLANNER -> Res.string.helpers_preset_co_planner
        PermissionPreset.FULL_SUPPORT -> Res.string.helpers_preset_full_support
    }

internal fun HelpersProblem.words(): StringResource =
    when (this) {
        HelpersProblem.NO_CONTACT -> Res.string.helpers_no_contact
        HelpersProblem.OUT_OF_DATE -> Res.string.helpers_out_of_date
    }

internal fun ProposalProblem.Reason.words(): StringResource =
    when (this) {
        ProposalProblem.Reason.NO_CONTACT -> Res.string.helpers_no_contact
        ProposalProblem.Reason.NOT_ADDED -> Res.string.helpers_proposal_not_added
    }
