package app.stow.client.reminders

import app.stow.api.OccurrenceOverridesDto
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.store.StoreFixtures
import app.stow.domain.MissedTasks
import app.stow.domain.RemindBefore
import app.stow.domain.ReminderSettings
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-5 reminder planning: fixed-time tasks and gentle repeats (spec 004 AC-4;
 * *Views* "Reminders" table; *Tasks* "Automatic re-planning" for the grace
 * period).
 *
 * Intended API (plan 004 "reminders/ReminderPlan.kt" and
 * "reminders/PlannedNotification.kt"), package `app.stow.client.reminders`,
 * pure, no I/O, time passed in:
 * - `fun planReminders(plan: ShownPlan, settings: ReminderSettings, viewPrefs: ... = default,
 *   snoozes: List<LocalSnooze> = emptyList(), zone: TimeZone, now: Instant): List<PlannedNotification>`
 *   — the notifications for the 48 hours from [now], at most the first 50,
 *   in time order. `viewPrefs` and `snoozes` are not used by these tests
 *   (snoozes are T-6) and need defaults.
 * - `data class PlannedNotification(id, at: Instant, kind: NotificationKind,
 *   actions: List<NotificationAction>, occurrenceId: String?, count: Int?, ...)`
 *   — [count] is the daily bundle's number of tasks, null for other kinds;
 *   channel and text key are T-7 and not tested here.
 * - `enum class NotificationKind { FIXED_TIME, GENTLE_REPEAT, DAILY_BUNDLE, OWN_REMINDER, BIRTHDAY }`
 * - `enum class NotificationAction { DONE, POSTPONE, OPEN }`
 *
 * Readings chosen where the spec is open:
 * - The reminder uses the occurrence's day and time (a moved occurrence
 *   reminds at its new slot, keeping the task's "remind before").
 * - Gentle repeat n comes 15 x n minutes after the reminder; one that would
 *   come after the occurrence's time plus its duration and the grace period is
 *   left out (spec 003 AC-41a).
 * - Own reminders belong to tasks open for the day only: an own-reminder
 *   override left on an occurrence after its task became fixed-time is
 *   ignored, and the task reminds by its "remind before".
 *
 * Scenario: see [ReminderFixtures]; it is Tuesday 15 December at 07:30,
 * tasks of 30 minutes, grace period 30 minutes, one gentle repeat unless a test says otherwise.
 */
class ReminderPlanFixedTimeTest {
    private val noRepeats = ReminderSettings(gentleRepeats = 0)
    private val threeRepeats = ReminderSettings(gentleRepeats = 3)

    @Test
    fun `AC-4 reminds a fixed-time task at its time with Done and Postpone`() {
        val dentist = fixedTask("dentist", TUESDAY, 10)

        val reminders = remind(planOf(dentist), settings = noRepeats)

        assertEquals(1, reminders.size)
        val reminder = reminders.single()
        assertEquals(NotificationKind.FIXED_TIME, reminder.kind)
        assertEquals(at(TUESDAY, 10), reminder.at)
        assertEquals(listOf(NotificationAction.DONE, NotificationAction.POSTPONE), reminder.actions)
        assertEquals(occurrenceId(dentist), reminder.occurrenceId)
    }

    @Test
    fun `AC-4 reminds a fixed-time task its remind-before minutes early`() {
        val expected =
            mapOf(
                RemindBefore.AT_TIME to at(TUESDAY, 12),
                RemindBefore.MIN_5 to at(TUESDAY, 11, 55),
                RemindBefore.MIN_15 to at(TUESDAY, 11, 45),
                RemindBefore.MIN_30 to at(TUESDAY, 11, 30),
                RemindBefore.MIN_60 to at(TUESDAY, 11),
            )

        expected.forEach { (before, time) ->
            val task = fixedTask("call", TUESDAY, 12, remindBefore = before)
            val reminders = remind(planOf(task), settings = noRepeats)
            assertEquals(listOf(time), reminders.timesOf(NotificationKind.FIXED_TIME), "remind $before")
        }
    }

    @Test
    fun `AC-4 reminds a moved fixed-time occurrence at its new slot with the same offset`() {
        val dentist = fixedTask("dentist", TUESDAY, 10, remindBefore = RemindBefore.MIN_30)
        val moved = occurrenceOf(dentist).copy(date = WEDNESDAY, time = LocalTime(14, 0), moveCount = 1)

        val reminders = remind(plan(listOf(dentist), listOf(moved)), settings = noRepeats)

        assertEquals(listOf(at(WEDNESDAY, 13, 30)), reminders.timesOf(NotificationKind.FIXED_TIME))
    }

    @Test
    fun `AC-4 adds one gentle repeat 15 minutes after the reminder by default`() {
        val dentist = fixedTask("dentist", TUESDAY, 10)

        val reminders = remind(planOf(dentist))

        assertEquals(listOf(at(TUESDAY, 10)), reminders.timesOf(NotificationKind.FIXED_TIME))
        val repeat = reminders.ofKind(NotificationKind.GENTLE_REPEAT).single()
        assertEquals(at(TUESDAY, 10, 15), repeat.at)
        assertEquals(listOf(NotificationAction.DONE, NotificationAction.POSTPONE), repeat.actions)
        assertEquals(occurrenceId(dentist), repeat.occurrenceId)
    }

    @Test
    fun `AC-4 adds no gentle repeat when the user chose none`() {
        val reminders = remind(planOf(fixedTask("dentist", TUESDAY, 10)), settings = noRepeats)

        assertTrue(reminders.ofKind(NotificationKind.GENTLE_REPEAT).isEmpty())
    }

    @Test
    fun `AC-4 adds up to three gentle repeats counted from an early reminder`() {
        val dentist = fixedTask("dentist", TUESDAY, 10, remindBefore = RemindBefore.MIN_15)

        val reminders = remind(planOf(dentist), settings = threeRepeats)

        assertEquals(listOf(at(TUESDAY, 9, 45)), reminders.timesOf(NotificationKind.FIXED_TIME))
        assertEquals(
            listOf(at(TUESDAY, 10), at(TUESDAY, 10, 15), at(TUESDAY, 10, 30)),
            reminders.timesOf(NotificationKind.GENTLE_REPEAT),
        )
    }

    @Test
    fun `AC-4 never repeats after the grace period has ended`() {
        // 10:00 and 30 minutes, then a grace period of 5 ends at 10:35: 10:15 and 10:30 come, 10:45 does not.
        val shortGrace = StoreFixtures.settings().copy(gracePeriodMinutes = 5)
        val dentist = fixedTask("dentist", TUESDAY, 10)

        val shown = plan(listOf(dentist), listOf(occurrenceOf(dentist)), shortGrace)

        val reminders = remind(shown, settings = threeRepeats)

        assertEquals(
            listOf(at(TUESDAY, 10, 15), at(TUESDAY, 10, 30)),
            reminders.timesOf(NotificationKind.GENTLE_REPEAT),
        )
    }

    @Test
    fun `AC-4 AC-41a repeats up to and at the end of the wait after the duration changed for this time`() {
        // The wait is 0. The task takes 10 minutes, so no repeat; for this time 15 or 45, so one or all three.
        val noWait = StoreFixtures.settings().copy(gracePeriodMinutes = 0)
        val dentist = fixedTask("dentist", TUESDAY, 10).copy(durationMinutes = 10)
        val repeatsWith =
            mapOf(null to emptyList(), 15 to listOf(15), 45 to listOf(15, 30, 45))

        repeatsWith.forEach { (minutes, repeats) ->
            val changed = minutes?.let { OccurrenceOverridesDto(durationMinutes = it) }
            val shown = plan(listOf(dentist), listOf(occurrenceOf(dentist, overrides = changed)), noWait)

            val reminders = remind(shown, settings = threeRepeats)

            assertEquals(repeats.map { at(TUESDAY, 10, it) }, reminders.timesOf(NotificationKind.GENTLE_REPEAT))
        }
    }

    @Test
    fun `AC-4 AC-41a gentle repeats are the same whatever is chosen for missed tasks`() {
        val dentist = fixedTask("dentist", TUESDAY, 10).copy(durationMinutes = 5)

        MissedTasks.entries.forEach { choice ->
            val settings = StoreFixtures.settings().copy(missedTasks = choice)
            val shown = plan(listOf(dentist), listOf(occurrenceOf(dentist)), settings)
            val reminders = remind(shown, settings = threeRepeats)

            // 10:05 and 30 minutes is 10:35, so 10:45 does not come.
            assertEquals(
                listOf(at(TUESDAY, 10, 15), at(TUESDAY, 10, 30)),
                reminders.timesOf(NotificationKind.GENTLE_REPEAT),
                "$choice",
            )
        }
    }

    @Test
    fun `AC-4 measures the grace period from the task time not from an early reminder`() {
        // Reminder 09:00 for a 10:00 task of 30 minutes; grace 10 minutes ends 10:40, so all
        // three repeats (09:15 to 09:45) come.
        val tightGrace = StoreFixtures.settings().copy(gracePeriodMinutes = 10)
        val dentist = fixedTask("dentist", TUESDAY, 10, remindBefore = RemindBefore.MIN_60)

        val shown = plan(listOf(dentist), listOf(occurrenceOf(dentist)), tightGrace)

        val reminders = remind(shown, settings = threeRepeats)

        assertEquals(
            listOf(at(TUESDAY, 9, 15), at(TUESDAY, 9, 30), at(TUESDAY, 9, 45)),
            reminders.timesOf(NotificationKind.GENTLE_REPEAT),
        )
    }

    @Test
    fun `AC-4 ignores an own reminder left on a task that became fixed-time`() {
        // The task was open for the day with an own reminder at 09:00 "only this time", then edited to 14:00.
        val call = fixedTask("call", TUESDAY, 14, remindBefore = RemindBefore.MIN_15)
        val lingering = occurrenceOf(call, overrides = OccurrenceOverridesDto(ownReminder = LocalTime(9, 0)))

        val reminders = remind(plan(listOf(call), listOf(lingering)), settings = noRepeats)

        assertTrue(reminders.ofKind(NotificationKind.OWN_REMINDER).isEmpty())
        assertEquals(listOf(at(TUESDAY, 13, 45)), reminders.map { it.at })
    }
}
