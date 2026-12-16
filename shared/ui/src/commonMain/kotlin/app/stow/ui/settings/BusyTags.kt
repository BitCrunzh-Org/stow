package app.stow.ui.settings

import kotlinx.datetime.DayOfWeek

// Test tags of the busy time page and editor (T-28), next to the constants in [SettingsTags]; never shown.

/** The row of the busy time at [index] in the list. */
fun SettingsTags.busy(index: Int): String = "settings-busy-$index"

/** The weekday chip of [day] in the busy editor. */
fun SettingsTags.busyDay(day: DayOfWeek): String = "settings-busy-day-$day"

/** The pause at [index] in the busy editor. */
fun SettingsTags.pause(index: Int): String = "settings-pause-$index"

/** The remove button of the pause at [index]. */
fun SettingsTags.pauseRemove(index: Int): String = "settings-pause-remove-$index"
