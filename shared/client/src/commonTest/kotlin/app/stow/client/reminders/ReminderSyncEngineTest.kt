package app.stow.client.reminders

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.client.sync.FakeActionsServer
import app.stow.client.sync.Phone
import app.stow.client.sync.answerFeed
import app.stow.client.sync.connectionLost
import app.stow.client.sync.pullConnectionLost
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * T-8 with the real sync engine and store (plan 004 "reminders/ReminderSync.kt",
 * "reminders/NotificationAnswers.kt"; spec 004 AC-9, AC-13, AC-22): the
 * reminders follow `SyncEngine.plan`, so a pull that changed the plan, a
 * settings change and Done from a notification all reach the scheduler, also
 * with no network.
 *
 * API: see [ReminderSyncTest] and [NotificationAnswersTest]; wired as the app
 * wires them (`plans = engine.plan`, `enqueue = engine::enqueue`).
 *
 * Readings chosen where the spec is open:
 * - "Its gentle repeats go away" (AC-13) is met by rescheduling: the shown
 *   plan shows the unsent Done at once, so the reminder and its repeats leave
 *   the scheduled list without waiting for the server.
 * - A reminder settings change is a plan change for AC-9: changing only the
 *   reminder settings must reach the scheduler.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen (the sync tests'
 * virtual time 0). The phone has a plan with the dentist on Monday at 11:00,
 * two gentle repeats (11:15, 11:30), plan settings as in [StoreFixtures].
 * Store tests run on the JVM target only (`storeTest`).
 */
class ReminderSyncEngineTest {
    private val dentist = fixedTask("dentist", MONDAY, 11)
    private val dentistOcc = occurrenceId(dentist)
    private val twoRepeats = ReminderSettingsDto(gentleRepeats = 2)

    private class Wired(
        val phone: Phone,
        val scheduler: FakeReminderScheduler,
        val sync: ReminderSync,
        val answers: NotificationAnswers,
    )

    /** The phone with the dentist's plan loaded and the reminders following its plan. */
    private suspend fun TestScope.wired(store: LocalStore): Wired {
        val feed =
            StoreFixtures.feed(
                cursor = 1,
                tasks = listOf(dentist),
                occurrences = listOf(occurrenceOf(dentist)),
                settings = StoreFixtures.settings(),
                reminderSettings = twoRepeats,
            )
        store.applyFeed(feed, FeedKind.SNAPSHOT, FIRST_PULL)
        val phone = Phone(store, FakeActionsServer(testScheduler), testScheduler)
        phone.engine.pull()
        val scheduler = FakeReminderScheduler()
        val snoozes = MemorySnoozes()
        val sync =
            ReminderSync(
                plans = phone.engine.plan,
                scheduler = scheduler,
                clock = phone.clock,
                zone = { ReminderFixtures.zone },
                snoozes = snoozes::snoozes,
            )
        val answers =
            NotificationAnswers(
                plans = phone.engine.plan,
                enqueue = phone.engine::enqueue,
                keepSnooze = snoozes::keep,
                reminders = sync,
                clock = phone.clock,
                zone = { ReminderFixtures.zone },
            )
        sync.start(backgroundScope)
        testScheduler.runCurrent()
        return Wired(phone, scheduler, sync, answers)
    }

    @Test
    fun `AC-9 schedules the reminders of the stored plan on app start`() =
        storeTest { harness ->
            val wired = wired(harness.openStore())

            assertEquals(
                listOf(at(MONDAY, 11), at(MONDAY, 11, 15), at(MONDAY, 11, 30)),
                wired.scheduler.of(dentistOcc).map { it.at },
            )
        }

    @Test
    fun `AC-9 reschedules after a pull that changed the plan`() =
        storeTest { harness ->
            val wired = wired(harness.openStore())
            val lunch = fixedTask("lunch", MONDAY, 13)
            val changes =
                StoreFixtures.feed(cursor = 2, tasks = listOf(lunch), occurrences = listOf(occurrenceOf(lunch)))
            wired.phone.server.thenPull(answerFeed(changes))

            wired.phone.engine.pull()
            testScheduler.runCurrent()

            val lunchReminders = wired.scheduler.of(occurrenceId(lunch))
            assertEquals(listOf(at(MONDAY, 13)), lunchReminders.timesOf(NotificationKind.FIXED_TIME))
        }

    @Test
    fun `AC-9 reschedules when the user changes the reminder settings`() =
        storeTest { harness ->
            val wired = wired(harness.openStore())

            wired.phone.engine.enqueue(Action.UpdateReminderSettings("", ReminderSettingsDto(gentleRepeats = 0)))
            testScheduler.runCurrent()

            assertEquals(emptyList(), wired.scheduler.pending.ofKind(NotificationKind.GENTLE_REPEAT))
            assertEquals(listOf(at(MONDAY, 11)), wired.scheduler.pending.timesOf(NotificationKind.FIXED_TIME))
        }

    @Test
    fun `AC-13 Done on a notification queues MarkDone and removes the reminder and its gentle repeats`() =
        storeTest { harness ->
            val wired = wired(harness.openStore())
            testScheduler.advanceTimeBy(1.hours)
            val reminder =
                wired.scheduler
                    .of(dentistOcc)
                    .ofKind(NotificationKind.FIXED_TIME)
                    .single()

            wired.answers.done(reminder)
            testScheduler.runCurrent()

            val queued =
                wired.phone.store
                    .pendingActions()
                    .map { it.action }
            val done = assertIs<Action.MarkDone>(queued.single())
            assertEquals(dentist.id to MONDAY, done.taskId to done.repeatDate)
            assertEquals(emptyList(), wired.scheduler.of(dentistOcc))
        }

    @Test
    fun `AC-13 Done on a notification works offline and the reminders stay gone`() =
        storeTest { harness ->
            val wired = wired(harness.openStore())
            wired.phone.server.otherwise = connectionLost
            wired.phone.server.pullOtherwise = pullConnectionLost
            testScheduler.advanceTimeBy(1.hours)
            val reminder =
                wired.scheduler
                    .of(dentistOcc)
                    .ofKind(NotificationKind.FIXED_TIME)
                    .single()

            wired.answers.done(reminder)
            testScheduler.advanceTimeBy(10.seconds)
            // The send fails and keeps retrying with backoff while there is no network.
            backgroundScope.launch { wired.phone.engine.sendDue() }
            testScheduler.advanceTimeBy(30.seconds)
            testScheduler.runCurrent()

            val queued =
                wired.phone.store
                    .pendingActions()
                    .map { it.action }
            assertIs<Action.MarkDone>(queued.single(), "still queued for when the network is back")
            assertEquals(emptyList(), wired.scheduler.of(dentistOcc))
        }

    @Test
    fun `AC-13 a second Done on the same notification queues nothing more`() =
        storeTest { harness ->
            val wired = wired(harness.openStore())
            testScheduler.advanceTimeBy(1.hours)
            val reminder =
                wired.scheduler
                    .of(dentistOcc)
                    .ofKind(NotificationKind.FIXED_TIME)
                    .single()

            wired.answers.done(reminder)
            wired.answers.done(reminder)

            assertEquals(
                1,
                wired.phone.store
                    .pendingActions()
                    .size,
            )
        }

    @Test
    fun `AC-22 a reminder whose task was marked done from a notification does not fire`() =
        storeTest { harness ->
            val wired = wired(harness.openStore())
            val repeat =
                wired.scheduler
                    .of(dentistOcc)
                    .ofKind(NotificationKind.GENTLE_REPEAT)
                    .first()
            testScheduler.advanceTimeBy(1.hours)
            val reminder =
                wired.scheduler
                    .of(dentistOcc)
                    .ofKind(NotificationKind.FIXED_TIME)
                    .single()
            wired.answers.done(reminder)
            testScheduler.runCurrent()

            testScheduler.advanceTimeBy(15.minutes)

            assertFalse(wired.sync.shouldFire(repeat))
        }
}
