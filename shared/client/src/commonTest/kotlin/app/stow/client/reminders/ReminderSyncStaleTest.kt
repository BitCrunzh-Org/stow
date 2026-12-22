package app.stow.client.reminders

import app.stow.api.ReminderSettingsDto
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
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * T-8 stale notifications (plan 004 "reminders/ReminderSync.kt"; spec 004
 * AC-22, with AC-8 and AC-13): a notification never fires for a task the
 * phone already knows is done, moved or deleted. Rescheduling cancels stale
 * ones (they are not in the list handed to `ReminderScheduler.replace`), and
 * where the platform can check when an alarm fires (Android), it asks
 * `ReminderSync.shouldFire(notification)` first and drops the notification on
 * false.
 *
 * API: see [ReminderSyncTest].
 *
 * Readings chosen where the spec is open:
 * - `shouldFire` answers for the clock's now (the moment the alarm went off)
 *   from the current shown plan, settings, zone and snoozes: true when
 *   planning for that plan, just before the notification's time, still gives
 *   a notification with the same id at the same time. So a moved, postponed
 *   or snoozed reminder's old alarm is dropped (the new one has the same id
 *   but another time), and a Done, Skipped or deleted occurrence's alarms,
 *   gentle repeats included, are dropped.
 * - An alarm that goes off a little late (inexact alarms, AC-10 fallback)
 *   still fires when nothing changed.
 * - The daily bundle has no occurrence: it still fires when its count
 *   changed (the rescheduled bundle has the same id and time), and is dropped
 *   when no task open for the day is left.
 *
 * Scenario: see [ReminderFixtures]; Tuesday 15 December, the dentist at
 * 12:00 with one gentle repeat at 12:15.
 */
class ReminderSyncStaleTest {
    private val dentist = fixedTask("dentist", TUESDAY, 12)
    private val dentistOcc = occurrenceId(dentist)

    private fun dentistWith(status: OccurrenceStatus): ShownPlan {
        val occurrence = occurrenceOf(dentist, status = status)
        return plan(listOf(dentist), listOf(occurrence))
    }

    /** A rig on [shown], started, with its first reminders scheduled. */
    private suspend fun TestScope.started(shown: ShownPlan): ReminderRig {
        val rig = ReminderRig(shown)
        rig.sync.start(backgroundScope)
        testScheduler.runCurrent()
        return rig
    }

    private fun ReminderRig.only(kind: NotificationKind): PlannedNotification = scheduler.pending.ofKind(kind).single()

    // Rescheduling cancels stale notifications

    @Test
    fun `AC-22 cancels the reminder and its gentle repeats of a task marked done`() =
        runTest {
            val rig = started(planOf(dentist))
            assertEquals(2, rig.scheduler.of(dentistOcc).size, "the reminder and one repeat")

            rig.plans.value = dentistWith(OccurrenceStatus.DONE)
            testScheduler.runCurrent()

            assertEquals(emptyList(), rig.scheduler.of(dentistOcc))
        }

    @Test
    fun `AC-22 cancels the reminders of a skipped occurrence`() =
        runTest {
            val rig = started(planOf(dentist))

            rig.plans.value = dentistWith(OccurrenceStatus.SKIPPED)
            testScheduler.runCurrent()

            assertEquals(emptyList(), rig.scheduler.of(dentistOcc))
        }

    @Test
    fun `AC-22 cancels the reminders of a deleted task`() =
        runTest {
            val lunch = fixedTask("lunch", TUESDAY, 13)
            val rig = started(planOf(dentist, lunch))

            rig.plans.value = planOf(lunch)
            testScheduler.runCurrent()

            assertEquals(emptyList(), rig.scheduler.of(dentistOcc))
            assertTrue(rig.scheduler.of(occurrenceId(lunch)).isNotEmpty(), "the other task keeps its reminder")
        }

    @Test
    fun `AC-22 moves the reminder of a task moved to a later time and keeps its id`() =
        runTest {
            val rig = started(planOf(dentist))
            val before = rig.only(NotificationKind.FIXED_TIME)

            rig.plans.value = plan(listOf(dentist), listOf(occurrenceOf(dentist, time = LocalTime(14, 0))))
            testScheduler.runCurrent()

            val after = rig.only(NotificationKind.FIXED_TIME)
            assertEquals(at(TUESDAY, 14), after.at)
            assertEquals(before.id, after.id)
        }

    @Test
    fun `AC-22 drops the old day of a task moved to another day`() =
        runTest {
            val rig = started(planOf(dentist))

            rig.plans.value = plan(listOf(dentist), listOf(occurrenceOf(dentist).copy(date = WEDNESDAY)))
            testScheduler.runCurrent()

            assertEquals(listOf(at(WEDNESDAY, 12)), rig.scheduler.pending.timesOf(NotificationKind.FIXED_TIME))
        }

    // The check when an alarm fires (Android)

    @Test
    fun `AC-22 lets a reminder fire when nothing changed`() =
        runTest {
            val rig = started(planOf(dentist))
            val reminder = rig.only(NotificationKind.FIXED_TIME)

            rig.clock.now = reminder.at

            assertTrue(rig.sync.shouldFire(reminder))
        }

    @Test
    fun `AC-22 lets a reminder fire that goes off a minute late when nothing changed`() =
        runTest {
            val rig = started(planOf(dentist))
            val reminder = rig.only(NotificationKind.FIXED_TIME)

            rig.clock.now = reminder.at + 1.minutes

            assertTrue(rig.sync.shouldFire(reminder))
        }

    @Test
    fun `AC-22 drops a reminder whose task was marked done after it was scheduled`() =
        runTest {
            // Done on another phone; the sync arrived, the alarm was not cancelled in time.
            val rig = started(planOf(dentist))
            val reminder = rig.only(NotificationKind.FIXED_TIME)
            rig.plans.value = dentistWith(OccurrenceStatus.DONE)

            rig.clock.now = reminder.at

            assertFalse(rig.sync.shouldFire(reminder))
        }

    @Test
    fun `AC-22 drops a gentle repeat whose task was marked done`() =
        runTest {
            val rig = started(planOf(dentist))
            val repeat = rig.only(NotificationKind.GENTLE_REPEAT)
            rig.plans.value = dentistWith(OccurrenceStatus.DONE)

            rig.clock.now = repeat.at

            assertFalse(rig.sync.shouldFire(repeat))
        }

    @Test
    fun `AC-22 drops a reminder whose task was deleted`() =
        runTest {
            val rig = started(planOf(dentist))
            val reminder = rig.only(NotificationKind.FIXED_TIME)
            rig.plans.value = plan(emptyList(), emptyList())

            rig.clock.now = reminder.at

            assertFalse(rig.sync.shouldFire(reminder))
        }

    @Test
    fun `AC-22 drops the old reminder of a task moved to a later time`() =
        runTest {
            val rig = started(planOf(dentist))
            val old = rig.only(NotificationKind.FIXED_TIME)
            rig.plans.value = plan(listOf(dentist), listOf(occurrenceOf(dentist, time = LocalTime(14, 0))))

            rig.clock.now = old.at

            assertFalse(rig.sync.shouldFire(old))
        }

    @Test
    fun `AC-22 lets the new reminder of a moved task fire at its new time`() =
        runTest {
            val rig = started(planOf(dentist))
            rig.plans.value = plan(listOf(dentist), listOf(occurrenceOf(dentist, time = LocalTime(14, 0))))
            testScheduler.runCurrent()
            val moved = rig.only(NotificationKind.FIXED_TIME)

            rig.clock.now = moved.at

            assertTrue(rig.sync.shouldFire(moved))
        }

    @Test
    fun `AC-22 drops the old reminder of a postponed reminder`() =
        runTest {
            val rig = started(planOf(dentist))
            val old = rig.only(NotificationKind.FIXED_TIME)
            rig.plans.value = plan(listOf(dentist), listOf(occurrenceOf(dentist).copy(postponedTo = LocalTime(12, 30))))

            rig.clock.now = old.at

            assertFalse(rig.sync.shouldFire(old))
        }

    @Test
    fun `AC-22 drops the old own reminder of a snoozed task`() =
        runTest {
            val walk = openTask("walk", TUESDAY, ownReminder = LocalTime(11, 0))
            val shown = planOf(walk).copy(reminderSettings = ReminderSettingsDto(gentleRepeats = 0))
            val rig = started(shown)
            val old = rig.only(NotificationKind.OWN_REMINDER)
            rig.snoozes.keep(LocalSnooze(occurrenceId(walk), TUESDAY, LocalTime(11, 30)), shown)

            rig.clock.now = old.at

            assertFalse(rig.sync.shouldFire(old))
        }

    @Test
    fun `AC-22 lets the daily bundle fire when its count changed`() =
        runTest {
            val laundry = openTask("laundry", TUESDAY)
            val dishes = openTask("dishes", TUESDAY)
            val rig = started(planOf(laundry, dishes))
            val bundle = rig.only(NotificationKind.DAILY_BUNDLE)
            rig.plans.value =
                plan(
                    listOf(laundry, dishes),
                    listOf(occurrenceOf(laundry, status = OccurrenceStatus.DONE), occurrenceOf(dishes)),
                )

            rig.clock.now = bundle.at

            assertTrue(rig.sync.shouldFire(bundle))
        }

    @Test
    fun `AC-22 drops the daily bundle when no task open for the day is left`() =
        runTest {
            val laundry = openTask("laundry", TUESDAY)
            val rig = started(planOf(laundry))
            val bundle = rig.only(NotificationKind.DAILY_BUNDLE)
            rig.plans.value = plan(listOf(laundry), listOf(occurrenceOf(laundry, status = OccurrenceStatus.DONE)))

            rig.clock.now = bundle.at

            assertFalse(rig.sync.shouldFire(bundle))
        }
}
