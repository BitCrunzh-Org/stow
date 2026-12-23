package app.stow.client.reminders

/**
 * The platform's answer whether exact alarms are allowed (spec 004 AC-10): the Reminders settings page shows
 * the fallback note when it is false. Android provides it from `AlarmManager`; where no platform provides one,
 * the answer is "allowed".
 */
fun interface ExactAlarms {
    fun allowed(): Boolean
}
