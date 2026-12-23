package app.stow.android.reminders

import app.stow.android.reminders.Kit.TUESDAY
import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.at
import app.stow.android.reminders.Kit.first
import app.stow.android.reminders.Kit.occurrenceOf
import app.stow.android.reminders.Kit.planOf
import app.stow.android.reminders.Kit.planned
import app.stow.android.reminders.Kit.task
import app.stow.api.Action
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-13 the buttons on a notification (spec 004 AC-13, AC-14): the action receiver hands the notification id
 * and the pressed button to `FiredReminders.press` (API in [FiredRemindersTest]), which answers through
 * `NotificationAnswers` (T-8) into the action queue, so it works without opening the app and offline.
 *
 * Readings chosen:
 * - Android shows at most three buttons on a notification, so Done + three postpone buttons do not fit. AC-14
 *   allows "three buttons where the platform allows only fixed buttons": Postpone replaces the notification
 *   (same request code, text, channel and tap) with the three choices 15 minutes, 30 minutes and 1 hour, and a
 *   choice postpones. The labels come from Compose resources (AC-23) in the real `ReminderNotifications`.
 * - Done removes the notification and every shown notification of the same occurrence (its gentle repeats and
 *   the first reminder), and cancels the occurrence's pending alarms at once, before any sync (AC-13 "the
 *   notification and its gentle repeats go away").
 * - A notification whose occurrence is no longer Planned is removed and nothing is sent (AC-22).
 * - Re-planning waiting for the grace period after the postponed time is the planner's handling of
 *   `PostponeReminder` (slice 002, T-6), not tested here.
 */
class FiredRemindersButtonsTest {
    private val dentist = appointment("dentist", 12)
    private val walk = task("walk").copy(ownReminder = LocalTime(11, 0))

    /** It is Tuesday at [now]; the notifications were scheduled at 07:30. */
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
    fun `AC-13 Done marks the occurrence done through the action queue`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)
            rig.fired.fire(reminder.id)

            rig.fired.press(reminder.id, ReminderButton.DONE)

            val done = assertIs<Action.MarkDone>(rig.queue.single())
            assertEquals(dentist.id, done.taskId)
            assertEquals(TUESDAY, done.repeatDate)
        }

    @Test
    fun `AC-13 Done removes the notification`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)
            rig.fired.fire(reminder.id)

            rig.fired.press(reminder.id, ReminderButton.DONE)

            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-13 Done cancels the gentle repeats still to come`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)
            val repeat = list.first(NotificationKind.GENTLE_REPEAT)
            rig.fired.fire(reminder.id)

            rig.fired.press(reminder.id, ReminderButton.DONE)

            assertTrue(repeat.id !in rig.alarms.idsPending(), "the 12:15 repeat should not ring any more")
        }

    @Test
    fun `AC-13 Done on a gentle repeat also removes the first reminder`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12, 15))
            val reminder = list.first(NotificationKind.FIXED_TIME)
            val repeat = list.first(NotificationKind.GENTLE_REPEAT)
            rig.fired.fire(reminder.id)
            rig.fired.fire(repeat.id)

            rig.fired.press(repeat.id, ReminderButton.DONE)

            assertTrue(rig.notifications.shown.isEmpty())
            assertIs<Action.MarkDone>(rig.queue.single())
        }

    @Test
    fun `AC-13 Done on an occurrence already done elsewhere sends nothing and removes the notification`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)
            rig.fired.fire(reminder.id)
            val done = occurrenceOf(dentist, status = OccurrenceStatus.DONE)
            rig.plans.value = ShownPlan(listOf(dentist), listOf(done), listOf(), null)

            rig.fired.press(reminder.id, ReminderButton.DONE)

            assertTrue(rig.queue.isEmpty())
            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-14 Postpone offers 15 minutes 30 minutes and 1 hour in the same notification`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
            val reminder = list.first(NotificationKind.FIXED_TIME)
            rig.fired.fire(reminder.id)
            val before = rig.notifications.shown.single()

            rig.fired.press(reminder.id, ReminderButton.POSTPONE)

            val choices = rig.notifications.shown.single()
            val three = listOf(ReminderButton.POSTPONE_15, ReminderButton.POSTPONE_30, ReminderButton.POSTPONE_60)
            assertEquals(three, choices.buttons)
            assertEquals(before.copy(buttons = three), choices)
            assertTrue(rig.queue.isEmpty(), "choosing to postpone sends nothing yet")
        }

    @Test
    fun `AC-14 a postpone choice on a fixed-time reminder sends PostponeReminder`() =
        runBlocking<Unit> {
            val minutes =
                mapOf(
                    ReminderButton.POSTPONE_15 to 15,
                    ReminderButton.POSTPONE_30 to 30,
                    ReminderButton.POSTPONE_60 to 60,
                )
            for ((button, expected) in minutes) {
                val (rig, list) = rigFor(planOf(dentist), at(TUESDAY, 12))
                val reminder = list.first(NotificationKind.FIXED_TIME)
                rig.fired.fire(reminder.id)

                rig.fired.press(reminder.id, button)

                val postponed = assertIs<Action.PostponeReminder>(rig.queue.single(), "$button")
                assertEquals(expected, postponed.minutes, "$button")
                assertEquals(dentist.id, postponed.taskId)
                assertTrue(rig.notifications.shown.isEmpty(), "the notification goes away after $button")
            }
        }

    @Test
    fun `AC-14 a postpone choice on an own reminder is a local snooze and sends nothing`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(walk), at(TUESDAY, 11))
            val reminder = list.first(NotificationKind.OWN_REMINDER)
            rig.fired.fire(reminder.id)

            rig.fired.press(reminder.id, ReminderButton.POSTPONE_30)

            assertTrue(rig.queue.isEmpty())
            assertEquals(LocalTime(11, 30), rig.snoozes.single().until)
            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-13 a button on a notification the phone does not know sends nothing`() =
        runBlocking<Unit> {
            val (rig, _) = rigFor(planOf(dentist), at(TUESDAY, 12))

            rig.fired.press("not-scheduled", ReminderButton.DONE)

            assertTrue(rig.queue.isEmpty())
        }
}
