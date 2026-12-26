package app.stow.client.reminders

import app.stow.api.ReminderSettingsDto
import app.stow.client.reminders.ReminderFixtures.THURSDAY
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.views.LocalSnooze
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-8 rescheduling (plan 004 "reminders/ReminderSync.kt"; spec 004 AC-9;
 * ADR-0008): the phone works out its notifications again and hands the whole
 * list to the platform scheduler on app start, after every plan change (a
 * sync that changed the plan, a local action, a settings change, as all of
 * them change the shown plan), when the time zone or the clock changes and
 * after a reboot.
 *
 * Intended API, package `app.stow.client.reminders`:
 * - `interface ReminderScheduler { suspend fun replace(notifications: List<PlannedNotification>);
 *   suspend fun cancelAll() }` — the port the Android and iOS `actual`s implement (T-13, T-15).
 *   `replace` makes the given list the full set of pending notifications: the
 *   platform cancels what is not in it and (re)schedules what is, by
 *   [PlannedNotification.id].
 * - `class ReminderSync(plans: StateFlow<ShownPlan?>, scheduler: ReminderScheduler, clock: Clock,
 *   zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
 *   snoozes: suspend (ShownPlan) -> List<LocalSnooze> = { emptyList() })`
 *   - `fun start(scope: CoroutineScope): Job` — reschedules for the current
 *     plan (app start) and for every new plan the flow gives, until the job
 *     is cancelled.
 *   - `suspend fun reschedule()` — reschedules now for the current plan; the
 *     shells call it on a time-zone or clock change and after a reboot.
 *   - `suspend fun shouldFire(notification: PlannedNotification): Boolean` — see
 *     [ReminderSyncStaleTest].
 *   The list handed over is `planReminders(plan, plan.reminders, zone(), clock.now(), snoozes(plan))`:
 *   settings come from the shown plan, the zone and now are read again on
 *   every reschedule.
 *
 * Readings chosen where the spec is open:
 * - While the shown plan is not known yet (null), nothing is replaced or
 *   cancelled: the notifications scheduled on the last run keep working
 *   offline (AC-9 "with the app closed and offline").
 * - Reminders arriving with the app closed is the platform's part (T-13,
 *   T-15, AC-25 walk-through) and not tested here.
 *
 * Scenario: see [ReminderFixtures]; Tuesday 15 December 07:30 in
 * Copenhagen (UTC+01:00), waking hours 08:00 to 22:00, grace 30 minutes.
 */
class ReminderSyncTest {
    private val noRepeats = ReminderSettingsDto(gentleRepeats = 0)
    private val dentist = fixedTask("dentist", TUESDAY, 12)
    private val doctor = fixedTask("doctor", THURSDAY, 9)

    @Test
    fun `AC-9 schedules the reminders of the plan when the app starts`() =
        runTest {
            val rig = ReminderRig(planOf(dentist))

            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()

            assertEquals(rig.expected(), rig.scheduler.pending)
            assertEquals(listOf(at(TUESDAY, 12)), rig.scheduler.pending.timesOf(NotificationKind.FIXED_TIME))
        }

    @Test
    fun `AC-9 leaves the scheduled reminders alone while the plan is not loaded yet`() =
        runTest {
            val lastRun = ReminderRig(planOf(dentist)).expected()
            val rig = ReminderRig(plan = null, scheduled = lastRun)

            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            rig.sync.reschedule()

            assertEquals(lastRun, rig.scheduler.pending)
        }

    @Test
    fun `AC-9 reschedules after a sync that added a task`() =
        runTest {
            val rig = ReminderRig(planOf(dentist))
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            val lunch = fixedTask("lunch", TUESDAY, 13)

            rig.plans.value = planOf(dentist, lunch)
            testScheduler.runCurrent()

            assertEquals(
                1,
                rig.scheduler
                    .of(occurrenceId(lunch))
                    .ofKind(NotificationKind.FIXED_TIME)
                    .size,
            )
            assertEquals(rig.expected(), rig.scheduler.pending)
        }

    @Test
    fun `AC-9 reschedules when the reminder settings change`() =
        runTest {
            val rig = ReminderRig(planOf(dentist))
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            assertTrue(
                rig.scheduler.pending
                    .ofKind(NotificationKind.GENTLE_REPEAT)
                    .isNotEmpty(),
                "one repeat",
            )

            rig.plans.value = planOf(dentist).copy(reminderSettings = noRepeats)
            testScheduler.runCurrent()

            assertEquals(emptyList(), rig.scheduler.pending.ofKind(NotificationKind.GENTLE_REPEAT))
            assertEquals(listOf(at(TUESDAY, 12)), rig.scheduler.pending.timesOf(NotificationKind.FIXED_TIME))
        }

    @Test
    fun `AC-9 reschedules in the new time zone when the phone changes zone`() =
        runTest {
            val rig = ReminderRig(planOf(dentist).copy(reminderSettings = noRepeats))
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            val helsinki = UtcOffset(hours = 2).asTimeZone()

            rig.zone = helsinki
            rig.sync.reschedule()

            val noonInHelsinki = LocalDateTime(TUESDAY, LocalTime(12, 0)).toInstant(helsinki)
            assertEquals(listOf(noonInHelsinki), rig.scheduler.pending.map { it.at })
        }

    @Test
    fun `AC-9 reschedules from the new time when the clock is changed`() =
        runTest {
            // At Tuesday 07:30 the 48-hour window ends Thursday 07:30: the doctor on Thursday 09:00 is not in it yet.
            val rig = ReminderRig(planOf(dentist, doctor).copy(reminderSettings = noRepeats))
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            assertEquals(listOf(at(TUESDAY, 12)), rig.scheduler.pending.map { it.at })

            rig.clock.now = at(WEDNESDAY, 12)
            rig.sync.reschedule()

            assertEquals(listOf(at(THURSDAY, 9)), rig.scheduler.pending.map { it.at }, "dentist passed, doctor due")
        }

    @Test
    fun `AC-9 schedules every reminder again after the phone restarts`() =
        runTest {
            val rig = ReminderRig(planOf(dentist, doctor))
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()

            rig.scheduler.reboot()
            rig.sync.reschedule()

            assertEquals(rig.expected(), rig.scheduler.pending)
            assertTrue(rig.scheduler.pending.isNotEmpty())
        }

    @Test
    fun `AC-9 reschedules with the snoozes on the phone`() =
        runTest {
            val walk = openTask("walk", TUESDAY, ownReminder = LocalTime(11, 0))
            val shown = planOf(walk).copy(reminderSettings = noRepeats)
            val rig = ReminderRig(shown)
            rig.snoozes.keep(LocalSnooze(occurrenceId(walk), TUESDAY, LocalTime(11, 30)), shown)

            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()

            assertEquals(listOf(at(TUESDAY, 11, 30)), rig.scheduler.pending.timesOf(NotificationKind.OWN_REMINDER))
        }

    @Test
    fun `AC-9 stops following the plan once its job is cancelled`() =
        runTest {
            val rig = ReminderRig(planOf(dentist))
            val job = rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            val before = rig.scheduler.pending

            job.cancel()
            rig.plans.value = planOf(dentist, doctor, fixedTask("lunch", TUESDAY, 13))
            testScheduler.runCurrent()

            assertEquals(before, rig.scheduler.pending)
        }
}
