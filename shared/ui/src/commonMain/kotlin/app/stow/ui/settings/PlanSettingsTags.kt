package app.stow.ui.settings

import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import kotlinx.datetime.DayOfWeek

// Test tags of the plan settings (T-28), next to the constants in [SettingsTags]; never shown to the user.

/** The tab of [page]. */
fun SettingsTags.page(page: SettingsPage): String = "settings-page-$page"

/** The minus (or earlier) button of the stepper whose value is tagged [tag]. */
fun SettingsTags.less(tag: String): String = "$tag-less"

/** The plus (or later) button of the stepper whose value is tagged [tag]. */
fun SettingsTags.more(tag: String): String = "$tag-more"

fun SettingsTags.energy(day: DayOfWeek): String = "settings-energy-$day"

fun SettingsTags.tasks(day: DayOfWeek): String = "settings-tasks-$day"

fun SettingsTags.wakingStart(day: DayOfWeek): String = "settings-waking-start-$day"

fun SettingsTags.wakingEnd(day: DayOfWeek): String = "settings-waking-end-$day"

/** The choice of [choice] for missed tasks. */
fun SettingsTags.missedTasks(choice: MissedTasks): String = "settings-missed-tasks-$choice"

fun SettingsTags.timeOfDayStart(part: PreferredTime): String = "settings-time-of-day-start-$part"

fun SettingsTags.timeOfDayEnd(part: PreferredTime): String = "settings-time-of-day-end-$part"
