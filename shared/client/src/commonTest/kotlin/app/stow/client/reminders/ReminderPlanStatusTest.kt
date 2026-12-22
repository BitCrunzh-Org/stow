package app.stow.client.reminders

import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.birthdayTask
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-5 reminder planning: only Planned occurrences get notifications (spec
 * 004 AC-4: "A task that is Done, Skipped, Missed, Waiting, Expired or
 * Cancelled gets no notification"). API: see [ReminderPlanFixedTimeTest].
 *
 * Reading chosen: an occurrence whose task is not in the plan (a stale row)
 * gets no notification, as there is nothing to remind of.
 *
 * Scenario: see [ReminderFixtures]; it is Tuesday 15 December at 07:30,
 * three gentle repeats so a stray repeat would show.
 */
class ReminderPlanStatusTest {
    private val notPlanned =
        listOf(
            OccurrenceStatus.DONE,
            OccurrenceStatus.SKIPPED,
            OccurrenceStatus.MISSED,
            OccurrenceStatus.WAITING,
            OccurrenceStatus.EXPIRED,
            OccurrenceStatus.CANCELLED,
        )

    private val threeRepeats = ReminderSettings(gentleRepeats = 3)

    @Test
    fun `AC-4 gives a fixed-time task that is not Planned no reminder and no repeats`() {
        val dentist = fixedTask("dentist", TUESDAY, 10)

        notPlanned.forEach { status ->
            val shown = plan(listOf(dentist), listOf(occurrenceOf(dentist, status = status)))
            val reminders = remind(shown, settings = threeRepeats)
            assertEquals(emptyList(), reminders, "status $status")
        }
    }

    @Test
    fun `AC-4 gives an open task that is not Planned no own reminder`() {
        val call = openTask("call", TUESDAY, ownReminder = LocalTime(14, 0))

        notPlanned.forEach { status ->
            val shown = plan(listOf(call), listOf(occurrenceOf(call, status = status)))
            val reminders = remind(shown, settings = threeRepeats)
            assertTrue(reminders.none { it.occurrenceId == occurrenceId(call) }, "status $status")
        }
    }

    @Test
    fun `AC-4 gives a birthday that is not Planned no reminder`() {
        val mum = birthdayTask("mum", WEDNESDAY)

        notPlanned.forEach { status ->
            val reminders = remind(plan(listOf(mum), listOf(occurrenceOf(mum, status = status))))
            assertTrue(reminders.ofKind(NotificationKind.BIRTHDAY).isEmpty(), "status $status")
        }
    }

    @Test
    fun `AC-4 counts no open task that is not Planned in the bundle`() {
        val planned = openTask("laundry", TUESDAY)
        val others = notPlanned.map { openTask(it.name.lowercase(), TUESDAY) to it }
        val tasks = listOf(planned) + others.map { it.first }
        val occurrences = listOf(occurrenceOf(planned)) + others.map { (task, s) -> occurrenceOf(task, status = s) }

        val bundles = remind(plan(tasks, occurrences)).ofKind(NotificationKind.DAILY_BUNDLE)

        assertEquals(listOf(1), bundles.map { it.count })
    }

    @Test
    fun `AC-4 gives an occurrence whose task is not in the plan no notification`() {
        val dentist = fixedTask("dentist", TUESDAY, 10)

        val reminders = remind(plan(emptyList(), listOf(occurrenceOf(dentist))))

        assertEquals(emptyList(), reminders)
    }
}
