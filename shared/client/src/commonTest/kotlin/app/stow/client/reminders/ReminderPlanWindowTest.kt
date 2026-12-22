package app.stow.client.reminders

import app.stow.client.reminders.ReminderFixtures.THURSDAY
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.birthdayTask
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.zoneTest
import app.stow.domain.RemindBefore
import app.stow.domain.ReminderSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-5 reminder planning: the 48-hour window and the cap of 50 (spec 004
 * AC-4; ADR-0008). API: see [ReminderPlanFixedTimeTest].
 *
 * Readings chosen where the spec is open:
 * - "The next 48 hours" are 48 real hours from now (an instant), so a
 *   daylight-saving change does not stretch or shrink the window; a
 *   notification whose time has already passed is not planned.
 * - The window holds a notification by its own time, not its task's time
 *   (a 60-minute "remind before" can bring a reminder into the window).
 * - `planReminders` itself returns at most 50: the earliest, whatever their
 *   kind, in time order.
 *
 * Scenario: see [ReminderFixtures]; no gentle repeats unless a test says so.
 */
class ReminderPlanWindowTest {
    private val noRepeats = ReminderSettings(gentleRepeats = 0)

    @Test
    fun `AC-4 plans no reminder whose time has passed but keeps its later repeat`() {
        val dentist = fixedTask("dentist", TUESDAY, 10)

        val reminders = remind(planOf(dentist), now = at(TUESDAY, 10, 5))

        assertEquals(listOf(NotificationKind.GENTLE_REPEAT), reminders.map { it.kind })
        assertEquals(listOf(at(TUESDAY, 10, 15)), reminders.map { it.at })
    }

    @Test
    fun `AC-4 plans no daily bundle once its time has passed today`() {
        val plan = planOf(openTask("laundry", TUESDAY), openTask("shopping", WEDNESDAY))

        val reminders = remind(plan, now = at(TUESDAY, 10, 30))

        assertEquals(listOf(at(WEDNESDAY, 10)), reminders.timesOf(NotificationKind.DAILY_BUNDLE))
    }

    @Test
    fun `AC-4 plans only the notifications in the next 48 hours`() {
        // Now is Tuesday 12:00, so the window ends Thursday 12:00.
        val plan = planOf(fixedTask("before", THURSDAY, 11, 30), fixedTask("after", THURSDAY, 12, 30))

        val reminders = remind(plan, now = at(TUESDAY, 12), settings = noRepeats)

        assertEquals(listOf(at(THURSDAY, 11, 30)), reminders.map { it.at })
    }

    @Test
    fun `AC-4 counts a reminder in the window by its own time not its task time`() {
        // Thursday 12:30 reminding 60 minutes early is at 11:30, inside; 13:00 reminding 30 early is at 12:30, outside.
        val early = fixedTask("early", THURSDAY, 12, 30, remindBefore = RemindBefore.MIN_60)
        val late = fixedTask("late", THURSDAY, 13, remindBefore = RemindBefore.MIN_30)

        val reminders = remind(planOf(early, late), now = at(TUESDAY, 12), settings = noRepeats)

        assertEquals(listOf(at(THURSDAY, 11, 30)), reminders.map { it.at })
    }

    @Test
    fun `AC-4 plans at most the first 50 notifications`() {
        // 30 appointments on Tuesday and 30 on Wednesday, every 20 minutes from 08:00.
        val tuesday = (0 until 30).map { fixedTask("tue-$it", TUESDAY, 8 + it / 3, it % 3 * 20) }
        val wednesday = (0 until 30).map { fixedTask("wed-$it", WEDNESDAY, 8 + it / 3, it % 3 * 20) }

        val reminders = remind(planOf(*(tuesday + wednesday).toTypedArray()), settings = noRepeats)

        assertEquals(50, reminders.size)
        val expected =
            tuesday.map { at(TUESDAY, it.time!!.hour, it.time!!.minute) } +
                wednesday.take(20).map { at(WEDNESDAY, it.time!!.hour, it.time!!.minute) }
        assertEquals(expected, reminders.map { it.at })
    }

    @Test
    fun `AC-4 keeps the earliest 50 whatever their kind`() {
        // A birthday at 08:00, the bundle at 10:00 and 50 appointments every 15 minutes from 08:15 to 20:30.
        // The appointments at 20:15 and 20:30 are left out.
        val appointments = (1..50).map { fixedTask("appt-$it", TUESDAY, 8 + it / 4, it % 4 * 15) }
        val others = listOf(birthdayTask("mum", TUESDAY), openTask("laundry", TUESDAY))

        val reminders = remind(planOf(*(others + appointments).toTypedArray()), settings = noRepeats)

        assertEquals(50, reminders.size)
        assertEquals(NotificationKind.BIRTHDAY, reminders.first().kind)
        assertEquals(listOf(at(TUESDAY, 10)), reminders.timesOf(NotificationKind.DAILY_BUNDLE))
        assertEquals(at(TUESDAY, 20), reminders.last().at)
    }

    @Test
    fun `AC-4 lists the notifications in time order`() {
        val plan =
            planOf(
                fixedTask("dinner", WEDNESDAY, 18),
                openTask("call", TUESDAY, ownReminder = LocalTime(15, 0)),
                birthdayTask("mum", WEDNESDAY),
                fixedTask("dentist", TUESDAY, 9),
                openTask("laundry", TUESDAY),
            )

        val reminders = remind(plan, settings = ReminderSettings(gentleRepeats = 2))

        assertEquals(reminders.sortedBy { it.at }, reminders)
        val kinds =
            setOf(
                NotificationKind.FIXED_TIME,
                NotificationKind.GENTLE_REPEAT,
                NotificationKind.DAILY_BUNDLE,
                NotificationKind.OWN_REMINDER,
                NotificationKind.BIRTHDAY,
            )
        assertEquals(kinds, reminders.map { it.kind }.toSet())
    }

    @Test
    fun `AC-4 counts 48 real hours across a daylight saving change`() =
        zoneTest("Europe/Copenhagen") {
            // Clocks go forward on Sunday 28 March 2027. From Saturday 12:00 the window ends Monday 13:00 local.
            val copenhagen = TimeZone.of("Europe/Copenhagen")
            val saturday = LocalDateTime(2027, 3, 27, 12, 0).toInstant(copenhagen)
            val monday = LocalDate(2027, 3, 29)
            val plan = planOf(fixedTask("inside", monday, 12, 30), fixedTask("outside", monday, 13, 30))

            val reminders = planReminders(plan = plan, settings = noRepeats, zone = copenhagen, now = saturday)

            val inside = LocalDateTime(monday, LocalTime(12, 30)).toInstant(copenhagen)
            assertEquals(listOf(inside), reminders.map { it.at })
        }
}
