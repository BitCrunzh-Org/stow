package app.stow.client.reminders

import app.stow.api.OccurrenceOverridesDto
import app.stow.api.TimeRangeDto
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.birthdayTask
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
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-5 reminder planning: the daily bundle, own reminders and birthdays
 * (spec 004 AC-4; *Views* "Reminders" table). API: see
 * [ReminderPlanFixedTimeTest].
 *
 * Readings chosen where the spec is open:
 * - The bundle comes once per day that has at least one task open for the
 *   day still Planned on it; a day with none gets no bundle. Its [count]
 *   is that number, and it has no occurrence id.
 * - An own reminder uses the occurrence's "only this time" own reminder when
 *   it has one, else the task's; it fires on the occurrence's day.
 * - An own reminder gets no gentle repeats: the *Views* table ties repeats to
 *   the grace period, which only fixed-time tasks have.
 * - The birthday reminder comes at the start of that weekday's waking hours
 *   from the plan settings, 08:00 (the *Tasks* default) before there are any.
 * - Whether birthdays and tasks with an own reminder also count in the
 *   bundle is left open: no test here depends on it.
 *
 * Scenario: see [ReminderFixtures]; it is Tuesday 15 December at 07:30,
 * the bundle at 10:00 unless a test says otherwise.
 */
class ReminderPlanOpenTasksTest {
    @Test
    fun `AC-4 bundles the tasks open for the day into one notification at 10 with Open`() {
        val plan = planOf(openTask("laundry", TUESDAY), openTask("dishes", TUESDAY), openTask("post", TUESDAY))

        val bundle = remind(plan).ofKind(NotificationKind.DAILY_BUNDLE).single()

        assertEquals(at(TUESDAY, 10), bundle.at)
        assertEquals(3, bundle.count)
        assertEquals(listOf(NotificationAction.OPEN), bundle.actions)
        assertNull(bundle.occurrenceId)
    }

    @Test
    fun `AC-4 sends the daily bundle at the time the user picked`() {
        val plan = planOf(openTask("laundry", TUESDAY))

        val reminders = remind(plan, settings = ReminderSettings(bundleTime = LocalTime(12, 30)))

        assertEquals(listOf(at(TUESDAY, 12, 30)), reminders.timesOf(NotificationKind.DAILY_BUNDLE))
    }

    @Test
    fun `AC-4 counts only the open tasks still Planned that day in the bundle`() {
        val laundry = openTask("laundry", TUESDAY)
        val dishes = openTask("dishes", TUESDAY)
        val post = openTask("post", TUESDAY)
        val occurrences =
            listOf(
                occurrenceOf(laundry),
                occurrenceOf(dishes, status = OccurrenceStatus.DONE),
                occurrenceOf(post, status = OccurrenceStatus.SKIPPED),
            )

        val bundle = remind(plan(listOf(laundry, dishes, post), occurrences)).ofKind(NotificationKind.DAILY_BUNDLE)

        assertEquals(listOf(1), bundle.map { it.count })
    }

    @Test
    fun `AC-4 leaves fixed-time tasks out of the bundle count`() {
        val plan = planOf(openTask("laundry", TUESDAY), openTask("dishes", TUESDAY), fixedTask("dentist", TUESDAY, 15))

        val bundle = remind(plan).ofKind(NotificationKind.DAILY_BUNDLE).single()

        assertEquals(2, bundle.count)
    }

    @Test
    fun `AC-4 sends one bundle per day with the count for that day`() {
        val plan =
            planOf(openTask("laundry", TUESDAY), openTask("dishes", TUESDAY), openTask("shopping", WEDNESDAY))

        val bundles = remind(plan).ofKind(NotificationKind.DAILY_BUNDLE)

        assertEquals(listOf(at(TUESDAY, 10), at(WEDNESDAY, 10)), bundles.map { it.at })
        assertEquals(listOf(2, 1), bundles.map { it.count })
    }

    @Test
    fun `AC-4 sends no bundle on a day with no open task`() {
        val plan = planOf(fixedTask("dentist", TUESDAY, 15), openTask("shopping", WEDNESDAY))

        val reminders = remind(plan)

        assertEquals(listOf(at(WEDNESDAY, 10)), reminders.timesOf(NotificationKind.DAILY_BUNDLE))
    }

    @Test
    fun `AC-4 reminds an open task at its own reminder time with Done and Postpone`() {
        val call = openTask("call", TUESDAY, ownReminder = LocalTime(14, 0))

        val own = remind(planOf(call)).ofKind(NotificationKind.OWN_REMINDER).single()

        assertEquals(at(TUESDAY, 14), own.at)
        assertEquals(listOf(NotificationAction.DONE, NotificationAction.POSTPONE), own.actions)
        assertEquals(occurrenceId(call), own.occurrenceId)
    }

    @Test
    fun `AC-4 gives an open task without an own reminder no reminder of its own`() {
        val reminders = remind(planOf(openTask("laundry", TUESDAY)))

        assertTrue(reminders.none { it.occurrenceId != null })
    }

    @Test
    fun `AC-4 uses the own reminder changed for only this time`() {
        val call = openTask("call", TUESDAY, ownReminder = LocalTime(14, 0))
        val changed = occurrenceOf(call, overrides = OccurrenceOverridesDto(ownReminder = LocalTime(16, 30)))

        val reminders = remind(plan(listOf(call), listOf(changed)))

        assertEquals(listOf(at(TUESDAY, 16, 30)), reminders.timesOf(NotificationKind.OWN_REMINDER))
    }

    @Test
    fun `AC-4 reminds at an own reminder set only this time on a task without one`() {
        val call = openTask("call", TUESDAY)
        val changed = occurrenceOf(call, overrides = OccurrenceOverridesDto(ownReminder = LocalTime(11, 0)))

        val reminders = remind(plan(listOf(call), listOf(changed)))

        assertEquals(listOf(at(TUESDAY, 11)), reminders.timesOf(NotificationKind.OWN_REMINDER))
    }

    @Test
    fun `AC-4 keeps the own reminder clock time when the open task moved to another day`() {
        val call = openTask("call", TUESDAY, ownReminder = LocalTime(14, 0))
        val moved = occurrenceOf(call).copy(date = WEDNESDAY, moveCount = 1)

        val reminders = remind(plan(listOf(call), listOf(moved)))

        assertEquals(listOf(at(WEDNESDAY, 14)), reminders.timesOf(NotificationKind.OWN_REMINDER))
    }

    @Test
    fun `AC-4 gives an own reminder no gentle repeats`() {
        val call = openTask("call", TUESDAY, ownReminder = LocalTime(14, 0))

        val reminders = remind(planOf(call), settings = ReminderSettings(gentleRepeats = 3))

        assertTrue(reminders.ofKind(NotificationKind.GENTLE_REPEAT).isEmpty())
    }

    @Test
    fun `AC-4 reminds of a birthday at the start of waking hours with Open`() {
        val mum = birthdayTask("mum", WEDNESDAY)

        val birthday = remind(planOf(mum)).ofKind(NotificationKind.BIRTHDAY).single()

        assertEquals(at(WEDNESDAY, 8), birthday.at)
        assertEquals(listOf(NotificationAction.OPEN), birthday.actions)
        assertEquals(occurrenceId(mum), birthday.occurrenceId)
    }

    @Test
    fun `AC-4 follows the waking hours of that weekday for a birthday`() {
        val base = StoreFixtures.settings()
        val lateWednesday = TimeRangeDto(LocalTime(9, 30), LocalTime(22, 0))
        val settings = base.copy(wakingHours = base.wakingHours + (DayOfWeek.WEDNESDAY to lateWednesday))
        val mum = birthdayTask("mum", WEDNESDAY)

        val reminders = remind(plan(listOf(mum), listOf(occurrenceOf(mum)), settings))

        assertEquals(listOf(at(WEDNESDAY, 9, 30)), reminders.timesOf(NotificationKind.BIRTHDAY))
    }

    @Test
    fun `AC-4 reminds of a birthday at 8 before any plan settings are synced`() {
        val mum = birthdayTask("mum", WEDNESDAY)

        val reminders = remind(plan(listOf(mum), listOf(occurrenceOf(mum)), settings = null))

        assertEquals(listOf(at(WEDNESDAY, 8)), reminders.timesOf(NotificationKind.BIRTHDAY))
    }
}
