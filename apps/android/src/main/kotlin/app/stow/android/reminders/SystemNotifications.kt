package app.stow.android.reminders

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.drawable.Icon
import app.stow.android.R

/**
 * [ReminderNotifications] on `NotificationManager` (spec 004 AC-10, AC-12 … AC-15). A notification is posted
 * under its request code with its occurrence id as tag, so all of an occurrence's notifications can go at
 * once. Channel names and button labels are Android string resources (AC-23).
 */
internal class SystemNotifications(
    private val context: Context,
) : ReminderNotifications {
    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun createChannels(channels: List<ChannelSpec>) {
        val ids = channels.map { it.id }.toSet()
        manager.notificationChannels.filter { it.id !in ids }.forEach { manager.deleteNotificationChannel(it.id) }
        manager.createNotificationChannels(channels.map(::channelOf))
    }

    override fun show(reminder: ShownReminder) {
        val builder =
            Notification
                .Builder(context, reminder.channelId)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(reminder.text)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(ReminderIntents.tap(context, reminder))
        reminder.buttons.forEach { button ->
            val label = context.getString(LABELS.getValue(button))
            val intent = ReminderIntents.button(context, reminder, button)
            builder.addAction(Notification.Action.Builder(null as Icon?, label, intent).build())
        }
        manager.notify(reminder.occurrenceId ?: NO_OCCURRENCE, reminder.requestCode, builder.build())
    }

    override fun remove(notificationId: String) {
        val code = RequestCodes.of(notificationId)
        manager.activeNotifications.filter { it.id == code }.forEach { manager.cancel(it.tag, it.id) }
    }

    override fun removeFor(occurrenceId: String) {
        manager.activeNotifications.filter { it.tag == occurrenceId }.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun channelOf(spec: ChannelSpec): NotificationChannel {
        val name = context.getString(NAMES.getValue(spec.kind))
        val importance =
            when (spec.kind) {
                ReminderChannel.REMINDERS, ReminderChannel.ANCHORED_CARE -> NotificationManager.IMPORTANCE_HIGH
                else -> NotificationManager.IMPORTANCE_DEFAULT
            }
        return NotificationChannel(spec.id, name, importance).apply {
            if (!spec.sound) setSound(null, null)
            enableVibration(spec.vibrate)
            setBypassDnd(spec.bypassDnd)
        }
    }

    private companion object {
        const val NO_OCCURRENCE = "stow"
        val NAMES =
            mapOf(
                ReminderChannel.REMINDERS to R.string.channel_reminders,
                ReminderChannel.ANCHORED_CARE to R.string.channel_anchored_care,
                ReminderChannel.BUNDLE_AND_NOTES to R.string.channel_bundle_and_notes,
                ReminderChannel.QUESTIONS to R.string.channel_questions,
            )
        val LABELS =
            mapOf(
                ReminderButton.DONE to R.string.button_done,
                ReminderButton.POSTPONE to R.string.button_postpone,
                ReminderButton.POSTPONE_15 to R.string.button_postpone_15,
                ReminderButton.POSTPONE_30 to R.string.button_postpone_30,
                ReminderButton.POSTPONE_60 to R.string.button_postpone_60,
                ReminderButton.OPEN to R.string.button_open,
            )
    }
}
