package app.stow.ui.settings

import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
import kotlinx.datetime.LocalTime

/**
 * What the Reminders and Follow-up pages report, each with the whole new value; [ReminderSettingsFlow] does the
 * work.
 */
interface ReminderSettingsActions {
    fun bundleTime(time: LocalTime)

    fun gentleRepeats(repeats: Int)

    fun showTitles(on: Boolean)

    fun sound(sound: ReminderSound)

    fun anchoredThroughFocus(on: Boolean)

    fun openTaskReminders(on: Boolean)

    fun followUp(level: FollowUpLevel)
}
