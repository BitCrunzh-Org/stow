package app.stow.ui.task

import app.stow.client.views.FormHelper
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_cancel_near_follow
import app.stow.ui.resources.task_form_helper_no_alerts
import app.stow.ui.resources.task_form_title
import org.jetbrains.compose.resources.StringResource

/**
 * Which of the form's fields show, and its words that speak to the user as the one the plan belongs to. As it is, it
 * is the phone's; a helper gets fewer fields and neutral words (spec 005 AC-30, AC-32).
 */
data class TaskFormLook(
    val dayAndTime: Boolean = true,
    val anchored: Boolean = true,
    val private: Boolean = true,
    val subtasks: Boolean = true,
    /** In the middle of the page and only as high as it needs, instead of all of it. */
    val inTheMiddle: Boolean = false,
    val titleLabel: StringResource = Res.string.task_form_title,
    val cancelNearFollow: StringResource = Res.string.task_form_cancel_near_follow,
    /** Whom the helper fields are about (spec 005 AC-42). */
    val helper: FormHelper = FormHelper.NONE,
    /** Says that [helper] may not get alerts. */
    val noAlerts: StringResource = Res.string.task_form_helper_no_alerts,
)
