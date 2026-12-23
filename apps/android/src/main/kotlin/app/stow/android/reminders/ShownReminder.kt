package app.stow.android.reminders

/** The buttons a shown reminder can carry (spec 004 AC-13, AC-14); the three postpone choices replace Postpone. */
enum class ReminderButton { DONE, POSTPONE, POSTPONE_15, POSTPONE_30, POSTPONE_60, OPEN }

/** Where tapping a reminder takes the user (spec 004 AC-15). */
sealed interface ReminderTap {
    data class TaskSheet(
        val occurrenceId: String,
    ) : ReminderTap

    data object Today : ReminderTap

    data object Week : ReminderTap
}

/**
 * A notification as it is put on screen. [text] already follows the lock-screen rules (spec 004 AC-7) and is
 * made on the phone only; it is never logged.
 */
data class ShownReminder(
    val notificationId: String,
    val requestCode: Int = RequestCodes.of(notificationId),
    val occurrenceId: String?,
    val channelId: String,
    val text: String,
    val buttons: List<ReminderButton>,
    val tap: ReminderTap,
)
