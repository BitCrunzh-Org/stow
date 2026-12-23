package app.stow.android.reminders

/** The system events after which the reminders are scheduled again (spec 004 AC-9, AC-10). */
enum class RescheduleTrigger { BOOT, CLOCK_CHANGED, ZONE_CHANGED, EXACT_ALARMS_CHANGED }

/** Maps a broadcast's action to its [RescheduleTrigger]; null for any other broadcast. */
object RescheduleTriggers {
    private const val EXACT_ALARMS_ACTION = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"

    private val byAction =
        mapOf(
            "android.intent.action.BOOT_COMPLETED" to RescheduleTrigger.BOOT,
            "android.intent.action.TIME_SET" to RescheduleTrigger.CLOCK_CHANGED,
            "android.intent.action.TIMEZONE_CHANGED" to RescheduleTrigger.ZONE_CHANGED,
            EXACT_ALARMS_ACTION to RescheduleTrigger.EXACT_ALARMS_CHANGED,
        )

    fun of(action: String?): RescheduleTrigger? = action?.let { byAction[it] }
}
