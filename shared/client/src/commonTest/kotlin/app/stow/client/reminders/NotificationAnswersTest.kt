package app.stow.client.reminders

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.birthdayTask
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.views.LocalSnooze
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-8 answering from a notification (plan 004
 * "reminders/NotificationAnswers.kt"; spec 004 AC-13, AC-14; *Views*
 * "Reminders", "Postpone"; decided question 2).
 *
 * Intended API, package `app.stow.client.reminders`:
 * - `class NotificationAnswers(plans: StateFlow<ShownPlan?>, enqueue: suspend (Action) -> Action,
 *   keepSnooze: suspend (LocalSnooze, ShownPlan) -> Unit, reminders: ReminderSync, clock: Clock,
 *   zone: () -> TimeZone = { TimeZone.currentSystemDefault() })`
 *   — in the app `enqueue` is `SyncEngine::enqueue` (the action queue, works
 *   offline) and `keepSnooze` is `StoredSnoozes::keep` from `shared/ui`.
 *   - `suspend fun done(notification: PlannedNotification): Boolean`
 *   - `suspend fun postpone(notification: PlannedNotification, minutes: Int): Boolean`
 *   Both return true when they queued an action or kept a snooze, false when
 *   they did nothing.
 *
 * Readings chosen where the spec is open:
 * - Done sends `MarkDone(taskId, repeatDate)` for the notification's
 *   occurrence, for its first reminder and its gentle repeats alike, and for
 *   the reminder of a task without a time (AC-4a). The repeat date names the
 *   occurrence, as everywhere else (slice 003 `Postpone`).
 * - Postpone takes 15, 30 or 60 minutes; any other number is a programming
 *   error (IllegalArgumentException), as in `Postpone.later`.
 * - Postpone on a fixed-time reminder (or its gentle repeat) sends
 *   `PostponeReminder(taskId, repeatDate, minutes)`, also for an Anchored
 *   task: it moves only the reminder, never the task. Re-planning waiting
 *   for the grace period after the postponed time is the server's and
 *   planner's handling of `PostponeReminder` (slice 002) and of planning
 *   (T-6), so it is not tested here.
 * - Postpone on an open task's own reminder, and on the reminder of a task
 *   without a time (AC-4a, also an open task), is a local snooze as in
 *   Next: `LocalSnooze(occurrenceId, today, now + minutes)` (until 23:59 at
 *   the latest), counted from when the button is pressed; nothing is sent.
 *   The reminders are then rescheduled so the own reminder rings at the
 *   snooze's end.
 * - A notification for an occurrence the plan no longer has, or that is no
 *   longer Planned, and a notification without that button (daily bundle,
 *   birthday) are answered with nothing (false).
 * - "Without opening the app" and the buttons on the lock screen are the
 *   platform's part (T-13, T-15, AC-25).
 *
 * Scenario: see [ReminderFixtures]; Tuesday 15 December in Copenhagen.
 */
class NotificationAnswersTest {
    private val dentist = fixedTask("dentist", TUESDAY, 12)
    private val walk = openTask("walk", TUESDAY, ownReminder = LocalTime(11, 0))

    private fun notification(
        kind: NotificationKind,
        occurrenceId: String?,
        at: Instant,
        actions: List<NotificationAction> = listOf(NotificationAction.DONE, NotificationAction.POSTPONE),
    ) = PlannedNotification(
        id = "n-$kind-$occurrenceId",
        at = at,
        kind = kind,
        actions = actions,
        occurrenceId = occurrenceId,
        textKey = NotificationTextKey.TASK_TITLE,
    )

    private val dentistReminder = notification(NotificationKind.FIXED_TIME, occurrenceId(dentist), at(TUESDAY, 12))
    private val dentistRepeat = notification(NotificationKind.GENTLE_REPEAT, occurrenceId(dentist), at(TUESDAY, 12, 15))
    private val walkReminder = notification(NotificationKind.OWN_REMINDER, occurrenceId(walk), at(TUESDAY, 11))

    // AC-13 Done

    @Test
    fun `AC-13 Done on a reminder marks that occurrence done through the action queue`() =
        runTest {
            val rig = ReminderRig(planOf(dentist), now = at(TUESDAY, 12))

            val answered = rig.answers.done(dentistReminder)

            assertTrue(answered)
            val done = assertIs<Action.MarkDone>(rig.queue.actions.single())
            assertEquals(dentist.id, done.taskId)
            assertEquals(TUESDAY, done.repeatDate)
        }

    @Test
    fun `AC-13 Done on a gentle repeat marks the same occurrence done`() =
        runTest {
            val rig = ReminderRig(planOf(dentist), now = at(TUESDAY, 12, 15))

            rig.answers.done(dentistRepeat)

            val done = assertIs<Action.MarkDone>(rig.queue.actions.single())
            assertEquals(dentist.id to TUESDAY, done.taskId to done.repeatDate)
        }

    @Test
    fun `AC-13 Done names a moved occurrence by its repeat date`() =
        runTest {
            // Planned for Monday, moved by the planner to Tuesday 12:00.
            val mondayDentist = fixedTask("dentist", MONDAY, 12)
            val moved = occurrenceOf(mondayDentist).copy(date = TUESDAY)
            val reminder = notification(NotificationKind.FIXED_TIME, moved.id, at(TUESDAY, 12))
            val rig = ReminderRig(plan(listOf(mondayDentist), listOf(moved)), now = at(TUESDAY, 12))

            rig.answers.done(reminder)

            val done = assertIs<Action.MarkDone>(rig.queue.actions.single())
            assertEquals(MONDAY, done.repeatDate)
        }

    @Test
    fun `AC-13 Done on an own reminder marks the open task done`() =
        runTest {
            val rig = ReminderRig(planOf(walk), now = at(TUESDAY, 11))

            rig.answers.done(walkReminder)

            val done = assertIs<Action.MarkDone>(rig.queue.actions.single())
            assertEquals(walk.id to TUESDAY, done.taskId to done.repeatDate)
        }

    @Test
    fun `AC-13 Done on the reminder of a task without a time marks it done`() =
        runTest {
            val laundry = openTask("laundry", TUESDAY)
            val reminder = notification(NotificationKind.OPEN_TASK, occurrenceId(laundry), at(TUESDAY, 15))
            val rig = ReminderRig(planOf(laundry), now = at(TUESDAY, 15))

            rig.answers.done(reminder)

            val done = assertIs<Action.MarkDone>(rig.queue.actions.single())
            assertEquals(laundry.id to TUESDAY, done.taskId to done.repeatDate)
        }

    @Test
    fun `AC-13 Done sends nothing for an occurrence already done`() =
        runTest {
            val shown = plan(listOf(dentist), listOf(occurrenceOf(dentist, status = OccurrenceStatus.DONE)))
            val rig = ReminderRig(shown, now = at(TUESDAY, 12))

            val answered = rig.answers.done(dentistReminder)

            assertFalse(answered)
            assertEquals(emptyList(), rig.queue.actions)
        }

    @Test
    fun `AC-13 Done sends nothing for a task that was deleted`() =
        runTest {
            val rig = ReminderRig(plan(emptyList(), emptyList()), now = at(TUESDAY, 12))

            val answered = rig.answers.done(dentistReminder)

            assertFalse(answered)
            assertEquals(emptyList(), rig.queue.actions)
        }

    @Test
    fun `AC-13 Done does nothing on the daily bundle`() =
        runTest {
            val laundry = openTask("laundry", TUESDAY)
            val openOnly = listOf(NotificationAction.OPEN)
            val bundle = notification(NotificationKind.DAILY_BUNDLE, null, at(TUESDAY, 10), openOnly)
            val rig = ReminderRig(planOf(laundry), now = at(TUESDAY, 10))

            val answered = rig.answers.done(bundle)

            assertFalse(answered)
            assertEquals(emptyList(), rig.queue.actions)
        }

    // AC-14 Postpone

    @Test
    fun `AC-14 Postpone on a fixed-time reminder sends PostponeReminder for 15 30 and 60 minutes`() =
        runTest {
            for (minutes in listOf(15, 30, 60)) {
                val rig = ReminderRig(planOf(dentist), now = at(TUESDAY, 12))

                val answered = rig.answers.postpone(dentistReminder, minutes)

                assertTrue(answered, "$minutes minutes")
                val postponed = assertIs<Action.PostponeReminder>(rig.queue.actions.single())
                val sent = Triple(postponed.taskId, postponed.repeatDate, postponed.minutes)
                assertEquals(Triple(dentist.id, TUESDAY, minutes), sent)
                assertEquals(emptyList(), rig.snoozes.kept, "nothing snoozed on the phone")
            }
        }

    @Test
    fun `AC-14 Postpone on a gentle repeat sends PostponeReminder`() =
        runTest {
            val rig = ReminderRig(planOf(dentist), now = at(TUESDAY, 12, 15))

            rig.answers.postpone(dentistRepeat, 15)

            val postponed = assertIs<Action.PostponeReminder>(rig.queue.actions.single())
            assertEquals(dentist.id to 15, postponed.taskId to postponed.minutes)
        }

    @Test
    fun `AC-14 Postpone on an Anchored fixed-time reminder only postpones the reminder`() =
        runTest {
            val medicine = fixedTask("medicine", TUESDAY, 9).copy(anchored = true)
            val reminder = notification(NotificationKind.FIXED_TIME, occurrenceId(medicine), at(TUESDAY, 9))
            val rig = ReminderRig(planOf(medicine), now = at(TUESDAY, 9))

            rig.answers.postpone(reminder, 30)

            val postponed = assertIs<Action.PostponeReminder>(rig.queue.actions.single())
            assertEquals(medicine.id to 30, postponed.taskId to postponed.minutes)
        }

    @Test
    fun `AC-14 Postpone on an own reminder is a local snooze and sends nothing`() =
        runTest {
            val rig = ReminderRig(planOf(walk), now = at(TUESDAY, 11, 2))

            val answered = rig.answers.postpone(walkReminder, 30)

            assertTrue(answered)
            assertEquals(emptyList(), rig.queue.actions)
            assertEquals(listOf(LocalSnooze(occurrenceId(walk), TUESDAY, LocalTime(11, 32))), rig.snoozes.kept)
        }

    @Test
    fun `AC-14 an own reminder snoozed from a notification rings again at the end of the snooze`() =
        runTest {
            val shown = planOf(walk).copy(reminderSettings = ReminderSettingsDto(gentleRepeats = 0))
            val rig = ReminderRig(shown, now = at(TUESDAY, 11, 2))
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()

            rig.answers.postpone(walkReminder, 60)
            testScheduler.runCurrent()

            assertEquals(listOf(at(TUESDAY, 12, 2)), rig.scheduler.pending.timesOf(NotificationKind.OWN_REMINDER))
        }

    @Test
    fun `AC-14 a snooze from a notification late in the evening ends at 23-59 the same day`() =
        runTest {
            val late = openTask("late", TUESDAY, ownReminder = LocalTime(23, 30))
            val reminder = notification(NotificationKind.OWN_REMINDER, occurrenceId(late), at(TUESDAY, 23, 30))
            val rig = ReminderRig(planOf(late), now = at(TUESDAY, 23, 30))

            rig.answers.postpone(reminder, 60)

            assertEquals(listOf(LocalSnooze(occurrenceId(late), TUESDAY, LocalTime(23, 59))), rig.snoozes.kept)
        }

    @Test
    fun `AC-14 Postpone on the reminder of a task without a time is a local snooze`() =
        runTest {
            val laundry = openTask("laundry", TUESDAY)
            val reminder = notification(NotificationKind.OPEN_TASK, occurrenceId(laundry), at(TUESDAY, 15))
            val rig = ReminderRig(planOf(laundry), now = at(TUESDAY, 15))

            rig.answers.postpone(reminder, 15)

            assertEquals(emptyList(), rig.queue.actions)
            assertEquals(listOf(LocalSnooze(occurrenceId(laundry), TUESDAY, LocalTime(15, 15))), rig.snoozes.kept)
        }

    @Test
    fun `AC-14 Postpone offers only 15 30 and 60 minutes`() =
        runTest {
            val rig = ReminderRig(planOf(dentist), now = at(TUESDAY, 12))

            assertFailsWith<IllegalArgumentException> { rig.answers.postpone(dentistReminder, 20) }
            assertEquals(emptyList(), rig.queue.actions)
        }

    @Test
    fun `AC-14 Postpone does nothing for an occurrence that is no longer planned`() =
        runTest {
            val shown = plan(listOf(dentist), listOf(occurrenceOf(dentist, status = OccurrenceStatus.DONE)))
            val rig = ReminderRig(shown, now = at(TUESDAY, 12))

            val answered = rig.answers.postpone(dentistReminder, 15)

            assertFalse(answered)
            assertEquals(emptyList(), rig.queue.actions)
            assertEquals(emptyList(), rig.snoozes.kept)
        }

    @Test
    fun `AC-14 Postpone does nothing on a birthday notification`() =
        runTest {
            val birthday = birthdayTask("mum", TUESDAY)
            val openOnly = listOf(NotificationAction.OPEN)
            val reminder = notification(NotificationKind.BIRTHDAY, occurrenceId(birthday), at(TUESDAY, 8), openOnly)
            val rig = ReminderRig(planOf(birthday), now = at(TUESDAY, 8))

            val answered = rig.answers.postpone(reminder, 15)

            assertFalse(answered)
            assertEquals(emptyList(), rig.queue.actions)
            assertEquals(emptyList(), rig.snoozes.kept)
        }
}
