package app.stow.android.reminders

import app.stow.ui.OpenRequest

/**
 * Turns a tapped reminder's extras into the shared app's [OpenRequest] (spec 004 AC-15): the occurrence id
 * opens that task's sheet and wins over the Today flag (the daily bundle); a blank id counts as none, and an
 * app start without either asks for nothing.
 */
object ReminderTaps {
    fun requestOf(
        occurrenceId: String?,
        today: Boolean,
    ): OpenRequest? {
        val id = occurrenceId?.takeIf { it.isNotBlank() }
        return when {
            id != null -> OpenRequest.TaskSheet(id)
            today -> OpenRequest.Today
            else -> null
        }
    }
}
