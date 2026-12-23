package app.stow.ui.settings

import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound

// Test tags of the reminder settings (spec 004 T-12), next to the constants in [SettingsTags]; never shown.

/** The choice of [repeats] gentle repeats. */
fun SettingsTags.gentleRepeats(repeats: Int): String = "settings-gentle-repeats-$repeats"

/** The choice of [sound] for reminders. */
fun SettingsTags.sound(sound: ReminderSound): String = "settings-sound-$sound"

/** The choice of [level] as the follow-up level. */
fun SettingsTags.followUp(level: FollowUpLevel): String = "settings-follow-up-$level"
