package app.stow.android.reminders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.stow.android.MainActivity

/**
 * The intents behind a reminder's alarm, buttons and tap. They carry the notification id and the occurrence
 * id only, never task text (design §8). The alarm and button receivers are not exported (spec 004 AC-13).
 */
internal object ReminderIntents {
    const val ALARM = "app.stow.android.reminders.ALARM"
    const val BUTTON = "app.stow.android.reminders.BUTTON."
    const val EXTRA_NOTIFICATION = "notification"
    const val EXTRA_OCCURRENCE = "occurrence"
    const val EXTRA_TODAY = "today"
    const val EXTRA_WEEK = "week"
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun alarm(
        context: Context,
        requestCode: Int,
        notificationId: String?,
        flags: Int = FLAGS,
    ): PendingIntent? {
        val intent = Intent(context, ReminderAlarmReceiver::class.java).setAction(ALARM)
        notificationId?.let { intent.putExtra(EXTRA_NOTIFICATION, it) }
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    fun button(
        context: Context,
        reminder: ShownReminder,
        button: ReminderButton,
    ): PendingIntent {
        if (button == ReminderButton.OPEN) return tap(context, reminder)
        val intent =
            Intent(context, ReminderButtonReceiver::class.java)
                .setAction(BUTTON + button.name)
                .putExtra(EXTRA_NOTIFICATION, reminder.notificationId)
        return PendingIntent.getBroadcast(context, reminder.requestCode, intent, FLAGS)
    }

    fun tap(
        context: Context,
        reminder: ShownReminder,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        when (val tap = reminder.tap) {
            is ReminderTap.TaskSheet -> intent.putExtra(EXTRA_OCCURRENCE, tap.occurrenceId)
            ReminderTap.Today -> intent.putExtra(EXTRA_TODAY, true)
            ReminderTap.Week -> intent.putExtra(EXTRA_WEEK, true)
        }
        return PendingIntent.getActivity(context, reminder.requestCode, intent, FLAGS)
    }

    /** The button pressed, from a button intent's action. */
    fun buttonOf(action: String?): ReminderButton? =
        action
            ?.removePrefix(BUTTON)
            ?.takeIf { action.startsWith(BUTTON) }
            ?.let { name -> ReminderButton.entries.firstOrNull { it.name == name } }
}
