package app.stow.android.reminders

import app.stow.client.reminders.PlannedNotification

/** A permission the app explains and then asks for (spec 004 AC-10). */
enum class PermissionAsk { NOTIFICATIONS, EXACT_ALARMS }

/** Which permissions were asked for already, kept on the phone across app starts. */
interface PermissionMarks {
    fun asked(ask: PermissionAsk): Boolean

    fun markAsked(ask: PermissionAsk)
}

/**
 * Which permission to ask for next (spec 004 AC-10): only when there is a reminder to schedule, each once,
 * notifications (Android 13+) before exact alarms (Android 14+).
 */
class ReminderPermissions(
    private val sdk: Int,
    private val notificationsGranted: () -> Boolean,
    private val exactAlarmsAllowed: () -> Boolean,
    private val marks: PermissionMarks,
) {
    /** The permission to explain and ask for now; null to ask nothing. */
    fun next(notifications: List<PlannedNotification>): PermissionAsk? =
        when {
            notifications.isEmpty() -> null
            needs(PermissionAsk.NOTIFICATIONS, NOTIFICATIONS_SDK, notificationsGranted) -> PermissionAsk.NOTIFICATIONS
            needs(PermissionAsk.EXACT_ALARMS, EXACT_ALARMS_SDK, exactAlarmsAllowed) -> PermissionAsk.EXACT_ALARMS
            else -> null
        }

    /** Records that the explanation and request for [ask] were shown. */
    fun asked(ask: PermissionAsk) = marks.markAsked(ask)

    private fun needs(
        ask: PermissionAsk,
        fromSdk: Int,
        granted: () -> Boolean,
    ): Boolean = sdk >= fromSdk && !marks.asked(ask) && !granted()

    private companion object {
        const val NOTIFICATIONS_SDK = 33
        const val EXACT_ALARMS_SDK = 34
    }
}
