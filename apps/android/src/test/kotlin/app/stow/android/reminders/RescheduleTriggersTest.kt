package app.stow.android.reminders

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-13 the system events that reschedule (spec 004 AC-9: "when the time zone or clock changes, after a
 * reboot (Android)"). The boot and time-change receiver maps the broadcast's action to a trigger and then
 * loads the phone's plan and calls `ReminderSync.reschedule()`; the mapping is plain Kotlin so it can be
 * tested without Android. That the receiver is declared for these actions is checked in the manifest test
 * (`shared/client` `AndroidRemindersShellTest`).
 *
 * API (names chosen by these tests), in `app.stow.android.reminders`:
 * `enum class RescheduleTrigger { BOOT, CLOCK_CHANGED, ZONE_CHANGED, EXACT_ALARMS_CHANGED }` and
 * `object RescheduleTriggers { fun of(action: String?): RescheduleTrigger? }`.
 *
 * Reading chosen: a change of the exact-alarm permission also reschedules, so alarms become exact as soon as
 * the user allows them (AC-10 "Exact alarms are used") and fall back when the permission is taken away.
 */
class RescheduleTriggersTest {
    @Test
    fun `AC-9 a reboot reschedules the reminders`() {
        assertEquals(RescheduleTrigger.BOOT, RescheduleTriggers.of("android.intent.action.BOOT_COMPLETED"))
    }

    @Test
    fun `AC-9 a clock change reschedules the reminders`() {
        assertEquals(RescheduleTrigger.CLOCK_CHANGED, RescheduleTriggers.of("android.intent.action.TIME_SET"))
    }

    @Test
    fun `AC-9 a time zone change reschedules the reminders`() {
        assertEquals(RescheduleTrigger.ZONE_CHANGED, RescheduleTriggers.of("android.intent.action.TIMEZONE_CHANGED"))
    }

    @Test
    fun `AC-10 a change of the exact-alarm permission reschedules the reminders`() {
        val action = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"

        assertEquals(RescheduleTrigger.EXACT_ALARMS_CHANGED, RescheduleTriggers.of(action))
    }

    @Test
    fun `AC-9 any other broadcast does not reschedule`() {
        assertNull(RescheduleTriggers.of("android.intent.action.AIRPLANE_MODE"))
        assertNull(RescheduleTriggers.of(null))
    }
}
