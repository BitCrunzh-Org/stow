package app.stow.ui.settings

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalTime

/**
 * What the Reminders and Follow-up pages show: [settings] are the synced reminder settings with the unsent
 * change on top (the AC-3 defaults before any sync); [exactAlarms] is false when the phone refused exact alarms,
 * and the AC-10 note then shows.
 */
data class ReminderSettingsState(
    val settings: ReminderSettingsDto = ReminderSettingsDto(),
    val exactAlarms: Boolean = true,
)

/**
 * The reminder settings' state holder (spec 004 AC-3, AC-10) over the shown [plan]. Each change sends one
 * `UpdateReminderSettings` with the whole settings to [enqueue], built on the latest shown settings, so quick
 * changes all stay; a change to the value it already has, or gentle repeats outside 0 to 3, send nothing.
 * [exactAlarms] asks the platform whether exact alarms are allowed; it is asked again on [refresh].
 */
class ReminderSettingsFlow(
    private val plan: StateFlow<ShownPlan?>,
    private val enqueue: suspend (Action) -> Action,
    private val exactAlarms: () -> Boolean = { true },
) {
    private val screen = MutableStateFlow(read())
    private val lock = Mutex()

    val state: StateFlow<ReminderSettingsState> = screen.asStateFlow()

    /** Reads the settings from the shown plan and asks about exact alarms again. */
    fun refresh() {
        screen.value = read()
    }

    suspend fun setBundleTime(time: LocalTime) = change { it.copy(bundleTime = time) }

    suspend fun setGentleRepeats(repeats: Int) =
        change { if (repeats in ReminderSettings.GENTLE_REPEATS) it.copy(gentleRepeats = repeats) else it }

    suspend fun setShowTitles(on: Boolean) = change { it.copy(showTitles = on) }

    suspend fun setSound(sound: ReminderSound) = change { it.copy(sound = sound) }

    suspend fun setAnchoredThroughFocus(on: Boolean) = change { it.copy(anchoredThroughFocus = on) }

    suspend fun setOpenTaskReminders(on: Boolean) = change { it.copy(openTaskReminders = on) }

    suspend fun setFollowUp(level: FollowUpLevel) = change { it.copy(followUp = level) }

    private suspend fun change(edit: (ReminderSettingsDto) -> ReminderSettingsDto) =
        lock.withLock {
            val before = plan.value.reminderSettings()
            val after = edit(before)
            if (after != before) enqueue(Action.UpdateReminderSettings(clientActionId = "", settings = after))
            refresh()
        }

    private fun read() = ReminderSettingsState(settings = plan.value.reminderSettings(), exactAlarms = exactAlarms())
}

/** The shown reminder settings, or the AC-3 defaults before any sync. */
private fun ShownPlan?.reminderSettings(): ReminderSettingsDto = this?.reminderSettings ?: ReminderSettingsDto()
