package app.stow.domain

import kotlinx.datetime.LocalTime

/** How a reminder sounds (spec 004 AC-3; *Views* "Reminders"). */
enum class ReminderSound { DEFAULT, VIBRATE, SILENT }

/** How much the app follows up on the day (spec 004 AC-3; *Views* "Follow-up levels"). */
enum class FollowUpLevel { NONE, LIGHT, DAILY }

/**
 * The user's reminder settings and follow-up level (spec 004 AC-3). Every
 * default is the *Views* default, so `ReminderSettings()` is what a new
 * account starts with. One gentle-repeat setting holds for all tasks (OQ-3),
 * and one switch reminds of tasks without a time (AC-4a, OQ-4), off by default.
 */
data class ReminderSettings(
    val bundleTime: LocalTime = DEFAULT_BUNDLE_TIME,
    val gentleRepeats: Int = 1,
    val showTitles: Boolean = true,
    val sound: ReminderSound = ReminderSound.DEFAULT,
    val anchoredThroughFocus: Boolean = false,
    val followUp: FollowUpLevel = FollowUpLevel.LIGHT,
    val openTaskReminders: Boolean = false,
) {
    init {
        require(gentleRepeats in GENTLE_REPEATS) { "gentle repeats must be 0 to 3" }
    }

    companion object {
        /** The daily bundle comes at 10:00 unless the user changes it. */
        val DEFAULT_BUNDLE_TIME = LocalTime(10, 0)

        /** The allowed number of gentle repeats. */
        val GENTLE_REPEATS = 0..3
    }
}
