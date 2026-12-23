package app.stow.android.reminders

import app.stow.client.reminders.ExactAlarms
import app.stow.client.reminders.PlannedNotification
import app.stow.client.reminders.ReminderScheduler
import app.stow.domain.ReminderSettings
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/**
 * The Android `ReminderScheduler` (spec 004 AC-9, AC-10, AC-12, AC-22; ADR-0008).
 *
 * [replace] makes the channels for the current [settings], cancels the alarms of what the [store] says was
 * scheduled and is not in the new list (also when an earlier process scheduled it), and sets every alarm in
 * the list again, exact when the phone allows it, since a reboot clears Android's alarms. The store also keeps
 * the notifications that went off in the last [KEEP_FIRED], so their buttons still work after a reschedule
 * (AC-13, AC-14); their alarms are not set again.
 *
 * Known limit: the store is one read-modify-write blob shared with the receivers, so a reschedule that races
 * a Done press can lose a fired entry; the press then finds nothing and the notification is only removed.
 */
class AndroidReminderScheduler(
    private val alarms: ReminderAlarms,
    private val notifications: ReminderNotifications,
    private val store: ScheduledReminders,
    private val clock: Clock = Clock.System,
    private val settings: () -> ReminderSettings,
) : ReminderScheduler,
    ExactAlarms {
    override suspend fun replace(notifications: List<PlannedNotification>) {
        this.notifications.createChannels(ReminderChannels.specs(settings()))
        val ids = notifications.map { it.id }.toSet()
        val before = store.load()
        val dropped = before.filter { it.id !in ids }
        dropped.forEach { alarms.cancel(RequestCodes.of(it.id)) }
        val exact = alarms.exactAllowed()
        notifications.forEach { alarms.set(RequestCodes.of(it.id), it.id, it.at, exact) }
        val now = clock.now()
        val fired = dropped.filter { it.at <= now && it.at > now - KEEP_FIRED }
        store.save(notifications + fired)
    }

    override suspend fun cancelAll() {
        store.load().forEach { alarms.cancel(RequestCodes.of(it.id)) }
        store.save(emptyList())
    }

    override fun allowed(): Boolean = alarms.exactAllowed()

    private companion object {
        val KEEP_FIRED = 24.hours
    }
}
