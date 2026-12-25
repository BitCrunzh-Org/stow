package app.stow.client.reminders

import app.stow.api.TimeRangeDto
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
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-6 reminder planning: waking hours (spec 004 AC-5; *Views* "Waking hours";
 * *Tasks* "Waking hours" for the day ending when waking hours end).
 *
 * API: `planReminders(plan, settings, zone, now, snoozes = emptyList())`,
 * see [ReminderPlanFixedTimeTest] and [ReminderPlanPostponeTest].
 *
 * Readings chosen where the spec is open:
 * - Waking hours are those of the notification's weekday in the plan
 *   settings, 08:00 to 22:00 before any are synced. A notification at the
 *   start of waking hours is inside them.
 * - A notification before waking hours is moved to their start that day; one
 *   after they end has no waking hours left that day and is dropped (for a
 *   task open for the day the day, its slot, ends with waking hours).
 * - "Fixed-time tasks the user placed outside them": the planner only places
 *   tasks inside waking hours, so a fixed-time occurrence whose time is
 *   outside waking hours was placed there by the user. All its notifications
 *   (reminder, early reminder, gentle repeats) come at their own times.
 * - A fixed-time task inside waking hours is not exempt: its early reminder
 *   before waking hours moves to their start, and a gentle repeat after
 *   waking hours end is dropped.
 * - A moved notification keeps its id (AC-8: ids come from the occurrence,
 *   kind and repeat number only).
 *
 * Scenario: see [ReminderFixtures]; it is Tuesday 15 December at 07:30,
 * waking hours 08:00 to 22:00 every day, grace period 30 minutes.
 */
class ReminderPlanWakingHoursTest {
    private val noRepeats = ReminderSettings(gentleRepeats = 0)
    private val threeRepeats = ReminderSettings(gentleRepeats = 3)

    /** Plan settings where Wednesday's waking hours run from 09:30 to 22:00. */
    private val lateWednesday =
        StoreFixtures.settings().let {
            val late = TimeRangeDto(LocalTime(9, 30), LocalTime(22, 0))
            it.copy(wakingHours = it.wakingHours + (DayOfWeek.WEDNESDAY to late))
        }

    @Test
    fun `AC-5 moves an own reminder before waking hours to the start of waking hours`() {
        val pills = openTask("pills", TUESDAY, ownReminder = LocalTime(7, 0))

        val reminder = remind(planOf(pills), now = at(TUESDAY, 6)).ofKind(NotificationKind.OWN_REMINDER).single()

        assertEquals(at(TUESDAY, 8), reminder.at)
        assertEquals(listOf(NotificationAction.DONE, NotificationAction.POSTPONE), reminder.actions)
        assertEquals(occurrenceId(pills), reminder.occurrenceId)
    }

    @Test
    fun `AC-5 keeps the id of a reminder moved to the start of waking hours`() {
        val early = openTask("pills", TUESDAY, ownReminder = LocalTime(7, 0))
        val inside = early.copy(ownReminder = LocalTime(9, 0))

        val moved = remind(planOf(early), now = at(TUESDAY, 6)).ofKind(NotificationKind.OWN_REMINDER).single()
        val unmoved = remind(planOf(inside), now = at(TUESDAY, 6)).ofKind(NotificationKind.OWN_REMINDER).single()

        assertEquals(unmoved.id, moved.id)
    }

    @Test
    fun `AC-5 moves a reminder to the start of the waking hours of its own weekday`() {
        // Wednesday's waking hours start at 09:30, so an own reminder at 08:00 comes at 09:30.
        val pills = openTask("pills", WEDNESDAY, ownReminder = LocalTime(8, 0))

        val reminders = remind(plan(listOf(pills), listOf(occurrenceOf(pills)), lateWednesday))

        assertEquals(listOf(at(WEDNESDAY, 9, 30)), reminders.timesOf(NotificationKind.OWN_REMINDER))
    }

    @Test
    fun `AC-5 uses waking hours from 8 to 22 before any plan settings are synced`() {
        val pills = openTask("pills", TUESDAY, ownReminder = LocalTime(7, 0))

        val reminders = remind(plan(listOf(pills), listOf(occurrenceOf(pills)), settings = null), now = at(TUESDAY, 6))

        assertEquals(listOf(at(TUESDAY, 8)), reminders.timesOf(NotificationKind.OWN_REMINDER))
    }

    @Test
    fun `AC-5 moves a daily bundle set before waking hours to the start of waking hours`() {
        val plan = planOf(openTask("laundry", TUESDAY), openTask("dishes", TUESDAY))

        val reminders = remind(plan, now = at(TUESDAY, 6), settings = ReminderSettings(bundleTime = LocalTime(6, 30)))

        val bundle = reminders.ofKind(NotificationKind.DAILY_BUNDLE).single()
        assertEquals(at(TUESDAY, 8), bundle.at)
        assertEquals(2, bundle.count)
    }

    @Test
    fun `AC-5 drops an own reminder that would come after waking hours end`() {
        // Waking hours end at 22:00, which is when the open task's day ends.
        val stretch = openTask("stretch", TUESDAY, ownReminder = LocalTime(23, 0))

        val reminders = remind(planOf(stretch))

        assertTrue(reminders.ofKind(NotificationKind.OWN_REMINDER).isEmpty())
    }

    @Test
    fun `AC-5 moves the early reminder of a fixed-time task to the start of waking hours`() {
        // An appointment at 08:15 reminding 30 minutes early would remind at 07:45, before waking hours.
        val doctor = fixedTask("doctor", WEDNESDAY, 8, 15, remindBefore = RemindBefore.MIN_30)

        val reminders = remind(planOf(doctor), settings = noRepeats)

        assertEquals(listOf(at(WEDNESDAY, 8)), reminders.timesOf(NotificationKind.FIXED_TIME))
    }

    @Test
    fun `AC-5 drops the gentle repeats that would come after waking hours end`() {
        // A call at 21:40 with three repeats: 21:55 comes, 22:10 and 22:25 are after waking hours.
        val call = fixedTask("call", TUESDAY, 21, 40)

        val reminders = remind(planOf(call), settings = threeRepeats)

        assertEquals(listOf(at(TUESDAY, 21, 40)), reminders.timesOf(NotificationKind.FIXED_TIME))
        assertEquals(listOf(at(TUESDAY, 21, 55)), reminders.timesOf(NotificationKind.GENTLE_REPEAT))
    }

    @Test
    fun `AC-5 reminds a fixed-time task the user placed before waking hours at its own time`() {
        // An early train on Wednesday at 06:30, before waking hours start at 08:00.
        val train = fixedTask("train", WEDNESDAY, 6, 30)

        val reminders = remind(planOf(train))

        assertEquals(listOf(at(WEDNESDAY, 6, 30)), reminders.timesOf(NotificationKind.FIXED_TIME))
        assertEquals(listOf(at(WEDNESDAY, 6, 45)), reminders.timesOf(NotificationKind.GENTLE_REPEAT))
    }

    @Test
    fun `AC-5 reminds a fixed-time task the user placed after waking hours with its early reminder`() {
        // A late concert on Tuesday at 22:30 reminding 15 minutes early, at 22:15.
        val concert = fixedTask("concert", TUESDAY, 22, 30, remindBefore = RemindBefore.MIN_15)

        val reminders = remind(planOf(concert), settings = noRepeats)

        assertEquals(listOf(at(TUESDAY, 22, 15)), reminders.timesOf(NotificationKind.FIXED_TIME))
    }

    @Test
    fun `AC-5 drops a snoozed own reminder that would come after waking hours end`() {
        // At 21:00 the user snoozed the task, whose own reminder is at 21:30, until 22:30.
        val stretch = openTask("stretch", TUESDAY, ownReminder = LocalTime(21, 30))
        val snooze = LocalSnooze(occurrenceId(stretch), TUESDAY, LocalTime(22, 30))

        val reminders = remind(planOf(stretch), now = at(TUESDAY, 21), snoozes = listOf(snooze))

        assertTrue(reminders.ofKind(NotificationKind.OWN_REMINDER).isEmpty())
    }
}
