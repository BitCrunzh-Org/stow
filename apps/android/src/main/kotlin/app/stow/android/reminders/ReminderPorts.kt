package app.stow.android.reminders

import app.stow.client.reminders.PlannedNotification
import kotlin.time.Instant

/** The phone's alarms (`AlarmManager`), named by request code. */
interface ReminderAlarms {
    fun exactAllowed(): Boolean

    fun set(
        requestCode: Int,
        notificationId: String,
        at: Instant,
        exact: Boolean,
    )

    fun cancel(requestCode: Int)
}

/** The phone's notifications and channels (`NotificationManager`). */
interface ReminderNotifications {
    /** Makes [channels] Stow's channels; Stow's channels not in the list are deleted. */
    fun createChannels(channels: List<ChannelSpec>)

    fun show(reminder: ShownReminder)

    fun remove(notificationId: String)

    /** Removes every shown notification of the occurrence. */
    fun removeFor(occurrenceId: String)
}

/** What was scheduled last, kept across process deaths and reboots; it holds no task text. */
interface ScheduledReminders {
    fun load(): List<PlannedNotification>

    fun save(notifications: List<PlannedNotification>)
}
