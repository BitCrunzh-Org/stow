package app.stow.ui.settings

import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
import kotlinx.datetime.LocalTime

/**
 * [ReminderSettingsActions] that write down every tap in [taps] as a short line, such as `bundle 10:30`,
 * `repeats 2`, `titles false`, `sound VIBRATE`, `focus true`, `open tasks true` or `follow up DAILY`, for the
 * reminder settings screen tests (spec 004 T-12).
 */
class RecordingReminderActions : ReminderSettingsActions {
    val taps = mutableListOf<String>()

    override fun bundleTime(time: LocalTime) {
        taps += "bundle $time"
    }

    override fun gentleRepeats(repeats: Int) {
        taps += "repeats $repeats"
    }

    override fun showTitles(on: Boolean) {
        taps += "titles $on"
    }

    override fun sound(sound: ReminderSound) {
        taps += "sound $sound"
    }

    override fun anchoredThroughFocus(on: Boolean) {
        taps += "focus $on"
    }

    override fun openTaskReminders(on: Boolean) {
        taps += "open tasks $on"
    }

    override fun followUp(level: FollowUpLevel) {
        taps += "follow up $level"
    }
}
