package app.stow.android.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.stow.android.R
import app.stow.client.reminders.planReminders
import app.stow.client.sync.ShownPlan
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * The AC-10 permission flow on screen (spec 004): when the shown plan first has a reminder to schedule, a
 * plain explanation, then the system's request; notifications first, then exact alarms, each once. Make it
 * in the activity's `onCreate`, so the request is registered in time.
 */
internal class PermissionPrompt(
    private val activity: ComponentActivity,
    marks: PermissionMarks,
) {
    private val notifications =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { showing = false }
    private val permissions =
        ReminderPermissions(Build.VERSION.SDK_INT, ::notificationsGranted, ::exactAlarmsAllowed, marks)
    private var showing = false

    /** Explains and asks for the next permission, if any, for [plan]. */
    fun check(plan: ShownPlan) {
        if (showing) return
        val due = planReminders(plan, plan.reminders, TimeZone.currentSystemDefault(), Clock.System.now())
        val ask = permissions.next(due) ?: return
        showing = true
        permissions.asked(ask)
        val (title, text) = WORDS.getValue(ask)
        AlertDialog
            .Builder(activity)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton(R.string.permission_continue) { _, _ -> request(ask) }
            .setNegativeButton(R.string.permission_not_now) { _, _ -> showing = false }
            .setOnCancelListener { showing = false }
            .show()
    }

    /** Shows the system's request; [showing] ends when the notification answer comes back, so asks never stack. */
    private fun request(ask: PermissionAsk) {
        if (ask == PermissionAsk.NOTIFICATIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (ask == PermissionAsk.EXACT_ALARMS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val uri = Uri.parse("package:${activity.packageName}")
            activity.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri))
            showing = false
        } else {
            showing = false
        }
    }

    private fun notificationsGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun exactAlarmsAllowed(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            activity.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private companion object {
        val WORDS =
            mapOf(
                PermissionAsk.NOTIFICATIONS to
                    (R.string.permission_notifications_title to R.string.permission_notifications_text),
                PermissionAsk.EXACT_ALARMS to
                    (R.string.permission_exact_alarms_title to R.string.permission_exact_alarms_text),
            )
    }
}
