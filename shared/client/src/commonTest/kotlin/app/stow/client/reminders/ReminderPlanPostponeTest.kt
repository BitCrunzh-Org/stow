package app.stow.client.reminders

import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.store.StoreFixtures
import app.stow.client.views.LocalSnooze
import app.stow.domain.RemindBefore
import app.stow.domain.ReminderSettings
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-6 reminder planning: postponed and snoozed reminders (spec 004 AC-6;
 * *Views* "Postpone"; *Tasks* "Automatic re-planning": the grace period
 * starts at the last postponed time).
 *
 * Intended API (plan 004 "reminders/ReminderPlan.kt"), package
 * `app.stow.client.reminders`, pure, no I/O, time passed in:
 * - `fun planReminders(plan: ShownPlan, settings: ReminderSettings, zone: TimeZone, now: Instant,
 *   snoozes: List<app.stow.client.views.LocalSnooze> = emptyList()): List<PlannedNotification>`
 *   — one new parameter with a default, so T-5 callers keep compiling. The
 *   plan's `viewPrefs` parameter is not needed: waking hours come from
 *   `plan.settings`.
 * - The snooze is `app.stow.client.views.LocalSnooze(occurrenceId, date, until: LocalTime)`,
 *   the value Next's "Later today" makes (`PostponeEffect.Snooze`) and the
 *   phone's `SnoozeKeeper.snoozes(plan)` gives back, keyed by the same
 *   occurrence id as [PlannedNotification.occurrenceId]. The store's
 *   `client.store.LocalSnooze` (task id, repeat date, instant) is only the
 *   storage row behind it.
 *
 * Readings chosen where the spec is open:
 * - `postponedTo` (an occurrence field, slice 002) is the time on the
 *   occurrence's day the reminder fires instead of its first reminder; the
 *   task's "remind before" does not apply to it, since it is already the
 *   time the user chose.
 * - Gentle repeat n then comes 15 x n minutes after `postponedTo`, up to the
 *   grace period after `postponedTo` and the task's duration (re-planning waits that long, AC-14).
 * - A snooze moves an open task's own reminder to the snooze's `until` on the
 *   snooze's date; it does not apply to the occurrence on another date or to
 *   an occurrence not in the plan.
 * - Postponing or snoozing keeps the notification ids (AC-8), so the phone
 *   replaces the scheduled notification rather than adding one.
 * - Not tested here (open, see the T-6 report): whether an own reminder gets
 *   gentle repeats after a snooze, what a snooze of an open task without an
 *   own reminder schedules, and a snooze that ends before the own reminder.
 *
 * Scenario: see [ReminderFixtures]; it is Tuesday 15 December at 07:30,
 * tasks of 30 minutes, grace period 30 minutes, one gentle repeat unless a test says otherwise.
 */
class ReminderPlanPostponeTest {
    private val noRepeats = ReminderSettings(gentleRepeats = 0)
    private val threeRepeats = ReminderSettings(gentleRepeats = 3)

    private val dentist = fixedTask("dentist", TUESDAY, 10)

    /** The dentist at 10:00 with its reminder postponed to [hour]:[minute]. */
    private fun dentistPostponedTo(
        hour: Int,
        minute: Int,
    ) = occurrenceOf(dentist).copy(postponedTo = LocalTime(hour, minute))

    @Test
    fun `AC-6 reminds a postponed fixed-time task at the postponed time instead of its own`() {
        val reminders = remind(plan(listOf(dentist), listOf(dentistPostponedTo(10, 30))), settings = noRepeats)

        assertEquals(listOf(at(TUESDAY, 10, 30)), reminders.map { it.at })
        val reminder = reminders.single()
        assertEquals(NotificationKind.FIXED_TIME, reminder.kind)
        assertEquals(listOf(NotificationAction.DONE, NotificationAction.POSTPONE), reminder.actions)
        assertEquals(occurrenceId(dentist), reminder.occurrenceId)
    }

    @Test
    fun `AC-6 reminds at the postponed time without the remind-before minutes`() {
        val early = fixedTask("dentist", TUESDAY, 10, remindBefore = RemindBefore.MIN_15)
        val postponed = occurrenceOf(early).copy(postponedTo = LocalTime(10, 15))

        val reminders = remind(plan(listOf(early), listOf(postponed)), settings = noRepeats)

        assertEquals(listOf(at(TUESDAY, 10, 15)), reminders.timesOf(NotificationKind.FIXED_TIME))
    }

    @Test
    fun `AC-6 counts gentle repeats from the postponed time`() {
        val reminders = remind(plan(listOf(dentist), listOf(dentistPostponedTo(10, 30))), settings = threeRepeats)

        assertEquals(
            listOf(at(TUESDAY, 10, 45), at(TUESDAY, 11), at(TUESDAY, 11, 15)),
            reminders.timesOf(NotificationKind.GENTLE_REPEAT),
        )
    }

    @Test
    fun `AC-6 ends gentle repeats at the grace period after the postponed time`() {
        // Postponed to 10:30 and 30 minutes long, then grace 5 minutes ends at 11:05: 10:45 and 11:00 come,
        // 11:15 does not. Counted from the task time (10:35) no repeat would come at all.
        val shortGrace = StoreFixtures.settings().copy(gracePeriodMinutes = 5)
        val shown = plan(listOf(dentist), listOf(dentistPostponedTo(10, 30)), shortGrace)

        val reminders = remind(shown, settings = threeRepeats)

        assertEquals(
            listOf(at(TUESDAY, 10, 45), at(TUESDAY, 11)),
            reminders.timesOf(NotificationKind.GENTLE_REPEAT),
        )
    }

    @Test
    fun `AC-6 keeps the repeats still to come after a postponed reminder has fired`() {
        // It is 10:35: the postponed reminder at 10:30 has passed, its three repeats have not.
        val shown = plan(listOf(dentist), listOf(dentistPostponedTo(10, 30)))

        val reminders = remind(shown, now = at(TUESDAY, 10, 35), settings = threeRepeats)

        assertEquals(listOf(at(TUESDAY, 10, 45), at(TUESDAY, 11), at(TUESDAY, 11, 15)), reminders.map { it.at })
    }

    @Test
    fun `AC-6 keeps the notification ids when a reminder is postponed`() {
        val before = remind(planOf(dentist), settings = threeRepeats)
        val after = remind(plan(listOf(dentist), listOf(dentistPostponedTo(10, 30))), settings = threeRepeats)

        assertEquals(before.map { it.id }, after.map { it.id })
    }

    @Test
    fun `AC-6 postpones only the reminder of the postponed occurrence`() {
        val call = fixedTask("call", TUESDAY, 14)
        val shown = plan(listOf(dentist, call), listOf(dentistPostponedTo(10, 30), occurrenceOf(call)))

        val reminders = remind(shown, settings = noRepeats)

        assertEquals(listOf(at(TUESDAY, 10, 30), at(TUESDAY, 14)), reminders.map { it.at })
    }

    @Test
    fun `AC-6 reminds a snoozed open task at the end of its snooze instead of its own reminder`() {
        val laundry = openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0))
        val snooze = LocalSnooze(occurrenceId(laundry), TUESDAY, LocalTime(11, 30))

        val reminders = remind(planOf(laundry), snoozes = listOf(snooze))

        val reminder = reminders.ofKind(NotificationKind.OWN_REMINDER).single()
        assertEquals(at(TUESDAY, 11, 30), reminder.at)
        assertEquals(listOf(NotificationAction.DONE, NotificationAction.POSTPONE), reminder.actions)
        assertEquals(occurrenceId(laundry), reminder.occurrenceId)
    }

    @Test
    fun `AC-6 keeps the id of a snoozed own reminder`() {
        val laundry = openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0))
        val snooze = LocalSnooze(occurrenceId(laundry), TUESDAY, LocalTime(11, 30))

        val before = remind(planOf(laundry)).ofKind(NotificationKind.OWN_REMINDER).single()
        val after = remind(planOf(laundry), snoozes = listOf(snooze)).ofKind(NotificationKind.OWN_REMINDER).single()

        assertEquals(before.id, after.id)
    }

    @Test
    fun `AC-6 honours a snooze only on its own day`() {
        // Snoozed on Tuesday, then the open task moved to Wednesday: Wednesday reminds at its own 11:00.
        val laundry = openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0))
        val moved = occurrenceOf(laundry).copy(date = WEDNESDAY, moveCount = 1)
        val snooze = LocalSnooze(occurrenceId(laundry), TUESDAY, LocalTime(11, 30))

        val reminders = remind(plan(listOf(laundry), listOf(moved)), snoozes = listOf(snooze))

        assertEquals(listOf(at(WEDNESDAY, 11)), reminders.timesOf(NotificationKind.OWN_REMINDER))
    }

    @Test
    fun `AC-6 ignores a snooze of an occurrence that is not in the plan`() {
        val laundry = openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0))
        val gone = LocalSnooze("occ-gone-$TUESDAY", TUESDAY, LocalTime(12, 0))

        val withSnooze = remind(planOf(laundry, dentist), snoozes = listOf(gone))

        assertEquals(remind(planOf(laundry, dentist)), withSnooze)
    }
}
