package app.stow.android.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import kotlin.time.Instant

/** [ReminderAlarms] on `AlarmManager` (spec 004 AC-9, AC-10): exact when allowed, else inexact; both wake the phone. */
internal class SystemAlarms(
    private val context: Context,
) : ReminderAlarms {
    private val manager = context.getSystemService(AlarmManager::class.java)

    override fun exactAllowed(): Boolean {
        val asksForExact = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        return !asksForExact || manager.canScheduleExactAlarms()
    }

    override fun set(
        requestCode: Int,
        notificationId: String,
        at: Instant,
        exact: Boolean,
    ) {
        val intent = ReminderIntents.alarm(context, requestCode, notificationId) ?: return
        val millis = at.toEpochMilliseconds()
        if (exact && exactAllowed()) {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent)
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, intent)
        }
    }

    override fun cancel(requestCode: Int) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        val intent = ReminderIntents.alarm(context, requestCode, null, flags) ?: return
        manager.cancel(intent)
        intent.cancel()
    }
}
