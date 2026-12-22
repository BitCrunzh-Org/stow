package app.stow.client.reminders

import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.birthdayTask
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.client.sync.ShownPlan
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-5 reminder planning: deterministic, with stable ids (spec 004 AC-8:
 * "the same input gives the same notification list with stable ids, so
 * rescheduling only changes what changed"). API: see
 * [ReminderPlanFixedTimeTest]; `PlannedNotification.id` may be any type with
 * value equality (plan 004: "stable hash of occurrence + kind + index").
 *
 * Readings chosen where the spec is open:
 * - A notification's id does not depend on where it sits in the list or on
 *   now, so other notifications keep their ids when one is added, removed or
 *   passes.
 * - The order of the tasks and occurrences in the synced plan is not part of
 *   the input: the same rows in another order give the same list.
 *
 * Scenario: see [ReminderFixtures]. Tuesday and Wednesday hold daily
 * medicine at 09:00 (one task, two occurrences), a dentist on Tuesday at
 * 13:00, a call with an own reminder at 15:00 and laundry open on Tuesday,
 * shopping open on Wednesday, and mum's birthday on Wednesday. Three gentle
 * repeats.
 */
class ReminderPlanStableIdsTest {
    private val settings = ReminderSettings(gentleRepeats = 3)
    private val medicine = fixedTask("medicine", TUESDAY, 9)
    private val dentist = fixedTask("dentist", TUESDAY, 13)
    private val call = openTask("call", TUESDAY, ownReminder = LocalTime(15, 0))
    private val laundry = openTask("laundry", TUESDAY)
    private val shopping = openTask("shopping", WEDNESDAY)
    private val mum = birthdayTask("mum", WEDNESDAY)

    private val tasks = listOf(medicine, dentist, call, laundry, shopping, mum)
    private val occurrences =
        listOf(
            occurrenceOf(medicine),
            occurrenceOf(medicine, date = WEDNESDAY),
            occurrenceOf(dentist),
            occurrenceOf(call),
            occurrenceOf(laundry),
            occurrenceOf(shopping),
            occurrenceOf(mum),
        )
    private val week: ShownPlan = plan(tasks, occurrences)

    @Test
    fun `AC-8 gives the same list for the same plan settings zone and now`() {
        val first = remind(week, settings = settings)
        val second = remind(plan(tasks.toList(), occurrences.toList()), settings = settings)

        assertTrue(first.isNotEmpty())
        assertEquals(first, second)
    }

    @Test
    fun `AC-8 gives every notification its own id`() {
        val reminders = remind(week, settings = settings)

        assertEquals(reminders.size, reminders.map { it.id }.toSet().size)
    }

    @Test
    fun `AC-8 gives the same list whatever order the plan rows come in`() {
        val reversed = plan(tasks.reversed(), occurrences.reversed())

        assertEquals(remind(week, settings = settings), remind(reversed, settings = settings))
    }

    @Test
    fun `AC-8 keeps the other notifications unchanged when a task is added`() {
        val before = remind(week, settings = settings)
        val dinner = fixedTask("dinner", WEDNESDAY, 18)
        val after = remind(plan(tasks + dinner, occurrences + occurrenceOf(dinner)), settings = settings)

        assertTrue(after.containsAll(before), "every earlier notification is still there, with the same id")
        assertTrue(after.any { it.occurrenceId == occurrenceId(dinner) })
    }

    @Test
    fun `AC-8 keeps the other notifications unchanged when a task is done`() {
        val before = remind(week, settings = settings)
        val done = OccurrenceStatus.DONE
        val doneDentist = occurrences.map { if (it.taskId == dentist.id) it.copy(status = done) else it }

        val after = remind(plan(tasks, doneDentist), settings = settings)

        assertEquals(before.filter { it.occurrenceId != occurrenceId(dentist) }, after)
    }

    @Test
    fun `AC-8 keeps the ids of the notifications still to come when time passes`() {
        val early = remind(week, settings = settings)
        val later = at(TUESDAY, 10, 5)

        val reminders = remind(week, now = later, settings = settings)

        assertEquals(early.filter { it.at > later }, reminders)
    }
}
