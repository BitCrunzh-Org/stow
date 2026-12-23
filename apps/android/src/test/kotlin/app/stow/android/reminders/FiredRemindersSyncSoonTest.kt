package app.stow.android.reminders

import app.stow.android.reminders.Kit.TUESDAY
import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.at
import app.stow.android.reminders.Kit.first
import app.stow.android.reminders.Kit.occurrenceOf
import app.stow.android.reminders.Kit.planOf
import app.stow.android.reminders.Kit.planned
import app.stow.api.Action
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-14 an answer from a notification reaches the server soon (spec 004 AC-13, AC-14 with the app closed, AC-21;
 * ADR-0015). With the app closed the sync engine is not running, so a Done or Postpone the button receiver
 * queued would wait for the next periodic run (up to 15-30 minutes). After a press that queued an action,
 * `FiredReminders` asks for one background sync soon; the app backs that with `SyncSchedule.requestSoon`, a
 * one-time WorkManager job with a network constraint that runs `BackgroundSync` (see `BackgroundSyncTest`).
 *
 * API (name chosen by these tests): `FiredReminders` gains the parameter `syncSoon: () -> Unit` (the app passes
 * `SyncSchedule::requestSoon`); the other parameters are as in [FiredRemindersTest].
 *
 * Readings chosen:
 * - Asked for after Done and after a postpone choice that queued an action; not when Postpone only shows the
 *   three choices, and not when the notification was stale and nothing was queued (AC-22).
 * - A local snooze of an open task's reminder sends nothing; whether it asks for a sync is left open.
 */
class FiredRemindersSyncSoonTest {
    private val dentist = appointment("dentist", 12)

    private fun rigFor(
        plan: ShownPlan,
        now: Instant,
    ): Pair<FiringRig, List<PlannedNotification>> {
        val rig = FiringRig(plan, now)
        val list = planned(plan)
        runBlocking { rig.schedule(list) }
        return rig to list
    }

    @Test
    fun `AC-13 Done on a notification asks for a background sync soon`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)

            rig.fired.press(reminder.id, ReminderButton.DONE)

            assertIs<Action.MarkDone>(rig.queue.single())
            assertTrue(rig.syncRequests > 0, "a sync should be asked for so the Done reaches the server soon")
        }

    @Test
    fun `AC-14 a postpone choice on a fixed-time reminder asks for a background sync soon`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)

            rig.fired.press(reminder.id, ReminderButton.POSTPONE_30)

            assertIs<Action.PostponeReminder>(rig.queue.single())
            assertTrue(rig.syncRequests > 0, "a sync should be asked for so the postpone reaches the server soon")
        }

    @Test
    fun `AC-14 showing the postpone choices asks for no sync`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)

            rig.fired.press(reminder.id, ReminderButton.POSTPONE)

            assertEquals(emptyList(), rig.queue)
            assertEquals(0, rig.syncRequests)
        }

    @Test
    fun `AC-22 Done on a notification whose task is already done asks for no sync`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)
            val done = occurrenceOf(dentist, status = OccurrenceStatus.DONE)
            rig.plans.value = rig.plans.value?.copy(occurrences = listOf(done))

            rig.fired.press(reminder.id, ReminderButton.DONE)

            assertEquals(emptyList(), rig.queue)
            assertEquals(0, rig.syncRequests)
        }
}
