package app.stow.android.reminders

import app.stow.client.reminders.NotificationAction
import app.stow.client.reminders.NotificationAnswers
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.reminders.ReminderSync
import app.stow.client.sync.ShownPlan

/**
 * An alarm going off and a button pressed on a notification (spec 004 AC-7, AC-9, AC-10, AC-12 … AC-15,
 * AC-22), with only the phone's [store] and [plan], so it works with the app closed and offline.
 *
 * [fire] shows the notification only when [ReminderSync.current] still gives it for the current plan, with
 * the text key, channel and sound of now. Done cancels the occurrence's pending alarms and removes its
 * notifications before it queues `MarkDone`; Postpone shows the same notification with the three choices; a
 * choice answers through [answers] and removes the notification. [text] makes the words on the phone; they
 * are never logged. After an answer that queued something, [syncSoon] asks for a background sync soon, so it
 * reaches the server with the app closed (spec 004 AC-13, AC-14, AC-21).
 */
@Suppress("LongParameterList") // the API the tests pin: the store, the plan and one port per Android service
class FiredReminders(
    private val store: ScheduledReminders,
    private val plan: suspend () -> ShownPlan?,
    private val sync: ReminderSync,
    private val answers: NotificationAnswers,
    private val alarms: ReminderAlarms,
    private val notifications: ReminderNotifications,
    private val text: suspend (PlannedNotification, ShownPlan) -> String,
    private val syncSoon: () -> Unit,
) {
    /** The alarm of [notificationId] went off. */
    suspend fun fire(notificationId: String) {
        val scheduled = find(notificationId) ?: return
        val shown = current(scheduled) ?: return
        notifications.show(shown)
    }

    /** [button] was pressed on the notification [notificationId]. */
    suspend fun press(
        notificationId: String,
        button: ReminderButton,
    ) {
        val notification = find(notificationId) ?: return
        val minutes = POSTPONE_MINUTES[button]
        when {
            button == ReminderButton.DONE -> done(notification)
            button == ReminderButton.POSTPONE -> offerPostpone(notification)
            minutes != null -> postpone(notification, minutes)
            else -> notifications.remove(notificationId)
        }
    }

    private fun find(id: String): PlannedNotification? = store.load().firstOrNull { it.id == id }

    /** The notification as it shows now; null without a plan or when it should not fire any more (AC-22). */
    private suspend fun current(scheduled: PlannedNotification): ShownReminder? {
        val plan = plan()
        val notification = plan?.let { sync.current(scheduled) } ?: return null
        val kind = ReminderChannels.of(notification, plan)
        val channel = ReminderChannels.specs(plan.reminders).first { it.kind == kind }
        return ShownReminder(
            notificationId = notification.id,
            occurrenceId = notification.occurrenceId,
            channelId = channel.id,
            text = text(notification, plan),
            buttons = notification.actions.map { BUTTONS.getValue(it) },
            tap = tapOf(notification),
        )
    }

    /** The morning note opens Week, a question Today (where its card is answered), a task reminder its sheet. */
    private fun tapOf(notification: PlannedNotification): ReminderTap =
        when (notification.kind) {
            NotificationKind.MORNING_NOTE -> ReminderTap.Week
            NotificationKind.APPOINTMENT_QUESTION, NotificationKind.DAY_FEELING_QUESTION -> ReminderTap.Today
            else -> notification.occurrenceId?.let { ReminderTap.TaskSheet(it) } ?: ReminderTap.Today
        }

    private suspend fun done(notification: PlannedNotification) {
        val _ = plan()
        notification.occurrenceId?.let { occurrence ->
            store.load().filter { it.occurrenceId == occurrence }.forEach { alarms.cancel(RequestCodes.of(it.id)) }
            notifications.removeFor(occurrence)
        }
        notifications.remove(notification.id)
        if (answers.done(notification)) syncSoon()
    }

    private suspend fun offerPostpone(notification: PlannedNotification) {
        val shown = current(notification)
        if (shown == null) {
            notifications.remove(notification.id)
        } else {
            notifications.show(shown.copy(buttons = POSTPONE_MINUTES.keys.toList()))
        }
    }

    private suspend fun postpone(
        notification: PlannedNotification,
        minutes: Int,
    ) {
        val _ = plan()
        notifications.remove(notification.id)
        if (answers.postpone(notification, minutes)) syncSoon()
    }

    private companion object {
        val POSTPONE_MINUTES =
            linkedMapOf(
                ReminderButton.POSTPONE_15 to 15,
                ReminderButton.POSTPONE_30 to 30,
                ReminderButton.POSTPONE_60 to 60,
            )
        val BUTTONS =
            mapOf(
                NotificationAction.DONE to ReminderButton.DONE,
                NotificationAction.POSTPONE to ReminderButton.POSTPONE,
                NotificationAction.OPEN to ReminderButton.OPEN,
            )
    }
}
