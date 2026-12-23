package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.client.reminders.FakeReminderScheduler
import app.stow.client.reminders.MemorySnoozes
import app.stow.client.reminders.NotificationAnswers
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.reminders.ReminderFixtures
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.reminders.ReminderSync
import app.stow.client.reminders.planReminders
import app.stow.client.store.FailingDriver
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.SqlDelightStore
import app.stow.client.store.StoreFixtures
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * T-14 the background sync run (spec 004 AC-21, and AC-9, AC-13, AC-14 with the app closed; ADR-0015): what
 * one periodic (or "soon") background job does, as plain common Kotlin, so the Android `CoroutineWorker` (and
 * later the iOS `BGAppRefreshTask` handler) stays a thin adapter that only maps the result.
 *
 * API (names chosen by these tests), in `app.stow.client.sync`:
 * - `enum class BackgroundResult { SUCCESS, RETRY }` (the worker maps them to `Result.success()` and
 *   `Result.retry()`).
 * - `class BackgroundSync(engine: SyncEngine, reminders: ReminderSync, signedIn: suspend () -> Boolean)` with
 *   `suspend fun run(): BackgroundResult`.
 * - `val BACKGROUND_SYNC_INTERVAL: Duration`, the periodic job's interval (ADR-0015: about every 15 to 30
 *   minutes; 15 minutes is WorkManager's minimum).
 *
 * Readings chosen where the spec and ADR are open:
 * - One run is one `SyncEngine.syncNow` (send the queue, then pull) and then `ReminderSync.reschedule`, in a
 *   process where the app is closed: the engine has not been started and `ReminderSync.start` is not
 *   collecting, so the run itself must reschedule (AC-9 "after every sync that changed the plan", AC-21).
 * - RETRY when the pull failed (no network, a 5xx), when an action is still queued because its send failed,
 *   or when the run threw on the phone; WorkManager's own backoff then tries again. SUCCESS otherwise.
 * - A 401 is SUCCESS: retrying cannot help, the session manager signs the phone out, and sign-out stops the
 *   periodic job ([BackgroundSyncSwitchTest]).
 * - Signed out, the run talks to no server and succeeds.
 * - A run does not wait out the engine's send backoff (2 s doubling to 5 min, slice 003 AC-14), which never
 *   ends while the server keeps failing: it ends well within the 10 minutes WorkManager gives a worker.
 * - Nothing here logs and the run gets no input data, so no task text leaves the phone's store (design §8);
 *   that is checked statically in `AndroidBackgroundSyncShellTest`.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen (the sync tests' virtual time 0). The phone's stored
 * plan has the dentist on Monday at 11:00 with no gentle repeats. The app is closed: a fresh process whose
 * engine has only been made.
 */
class BackgroundSyncTest {
    private val dentist = fixedTask("dentist", MONDAY, 11)
    private val dentistOcc = occurrenceId(dentist)
    private val noRepeats = ReminderSettingsDto(gentleRepeats = 0)

    private class ClosedApp(
        val phone: Phone,
        val scheduler: FakeReminderScheduler,
        val reminders: ReminderSync,
        val answers: NotificationAnswers,
        val background: BackgroundSync,
    )

    private suspend fun storeWithDentist(store: LocalStore): LocalStore {
        val feed =
            StoreFixtures.feed(
                cursor = 1,
                tasks = listOf(dentist),
                occurrences = listOf(occurrenceOf(dentist)),
                settings = StoreFixtures.settings(),
                reminderSettings = noRepeats,
            )
        store.applyFeed(feed, FeedKind.SNAPSHOT, FIRST_PULL)
        return store
    }

    /** The app closed: the engine made but not started, the reminders not following the plan by themselves. */
    private fun TestScope.closedApp(
        store: LocalStore,
        signedIn: Boolean = true,
    ): ClosedApp {
        val phone = Phone(store, FakeActionsServer(testScheduler), testScheduler)
        val scheduler = FakeReminderScheduler()
        val snoozes = MemorySnoozes()
        val reminders =
            ReminderSync(phone.engine.plan, scheduler, phone.clock, { ReminderFixtures.zone }, snoozes::snoozes)
        val answers =
            NotificationAnswers(
                plans = phone.engine.plan,
                enqueue = phone.engine::enqueue,
                keepSnooze = snoozes::keep,
                reminders = reminders,
                clock = phone.clock,
                zone = { ReminderFixtures.zone },
            )
        val background = BackgroundSync(phone.engine, reminders, signedIn = { signedIn })
        return ClosedApp(phone, scheduler, reminders, answers, background)
    }

    /**
     * The dentist's reminder as the phone scheduled it, read in the receiver's fresh process (engine.load).
     * It was planned a minute before it fired, so it is planned from just before now (its time is now).
     */
    private suspend fun ClosedApp.dentistReminder(): PlannedNotification {
        phone.engine.load()
        val plan = phone.engine.plan.value ?: error("the stored plan should load")
        val scheduledAt = phone.clock.now() - 1.minutes
        return planReminders(plan, plan.reminders, ReminderFixtures.zone, scheduledAt, emptyList())
            .ofKind(NotificationKind.FIXED_TIME)
            .single { it.occurrenceId == dentistOcc }
    }

    private suspend fun ClosedApp.queued(): List<Action> = phone.store.pendingActions().map { it.action }

    @Test
    fun `AC-21 the periodic background sync runs about every 15 to 30 minutes`() {
        assertTrue(
            BACKGROUND_SYNC_INTERVAL in 15.minutes..30.minutes,
            "the interval should be 15 to 30 minutes, was $BACKGROUND_SYNC_INTERVAL",
        )
    }

    @Test
    fun `AC-21 a background run pulls a change made elsewhere and moves the reminder with the app closed`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            val lunch = fixedTask("lunch", MONDAY, 13)
            val movedElsewhere =
                StoreFixtures.feed(
                    cursor = 2,
                    tasks = listOf(lunch),
                    occurrences = listOf(occurrenceOf(dentist, time = LocalTime(14, 0)), occurrenceOf(lunch)),
                )
            app.phone.server.thenPull(answerFeed(movedElsewhere))

            val result = app.background.run()

            assertEquals(BackgroundResult.SUCCESS, result)
            assertEquals(listOf(at(MONDAY, 14)), app.scheduler.of(dentistOcc).timesOf(NotificationKind.FIXED_TIME))
            assertEquals(
                listOf(at(MONDAY, 13)),
                app.scheduler.of(occurrenceId(lunch)).timesOf(NotificationKind.FIXED_TIME),
            )
        }

    @Test
    fun `AC-21 a background run that found no change leaves the reminders of the phone's plan scheduled`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))

            val result = app.background.run()

            assertEquals(BackgroundResult.SUCCESS, result)
            assertEquals(listOf(at(MONDAY, 11)), app.scheduler.of(dentistOcc).timesOf(NotificationKind.FIXED_TIME))
        }

    @Test
    fun `AC-13 a Done pressed with the app closed reaches the server on the next background run`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            testScheduler.advanceTimeBy(1.hours)
            app.answers.done(app.dentistReminder())
            testScheduler.runCurrent()
            assertEquals(emptyList(), app.phone.server.batches, "with the app closed nothing sends the Done by itself")

            val result = app.background.run()

            assertEquals(BackgroundResult.SUCCESS, result)
            val sent =
                assertIs<Action.MarkDone>(
                    app.phone.server.batches
                        .flatMap { it.actions }
                        .single(),
                )
            assertEquals(dentist.id to MONDAY, sent.taskId to sent.repeatDate)
            assertEquals(emptyList(), app.queued(), "the Done has left the queue")
        }

    @Test
    fun `AC-13 a background run sends the queue before it pulls`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            testScheduler.advanceTimeBy(1.hours)
            app.answers.done(app.dentistReminder())

            app.background.run()

            assertEquals(listOf(SENT, PULLED), app.phone.server.log)
        }

    @Test
    fun `AC-14 a Postpone pressed with the app closed reaches the server on the next background run`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            testScheduler.advanceTimeBy(1.hours)
            app.answers.postpone(app.dentistReminder(), 30)

            val result = app.background.run()

            assertEquals(BackgroundResult.SUCCESS, result)
            val sent =
                assertIs<Action.PostponeReminder>(
                    app.phone.server.batches
                        .flatMap { it.actions }
                        .single(),
                )
            assertEquals(Triple(dentist.id, MONDAY, 30), Triple(sent.taskId, sent.repeatDate, sent.minutes))
            assertEquals(emptyList(), app.queued())
        }

    @Test
    fun `AC-21 a background run without network asks to be retried and keeps the Done queued`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            app.phone.server.otherwise = connectionLost
            app.phone.server.pullOtherwise = pullConnectionLost
            testScheduler.advanceTimeBy(1.hours)
            app.answers.done(app.dentistReminder())
            val startedAt = testScheduler.currentTime

            val result = app.background.run()

            assertEquals(BackgroundResult.RETRY, result)
            assertIs<Action.MarkDone>(app.queued().single(), "still queued for the next run")
            assertTrue(
                testScheduler.currentTime - startedAt < 10.minutes.inWholeMilliseconds,
                "the run ends within WorkManager's 10 minutes instead of waiting out the send backoff",
            )
        }

    @Test
    fun `AC-21 a background run whose send the server cannot take now asks to be retried`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            app.phone.server.otherwise = status(HttpStatusCode.ServiceUnavailable)
            testScheduler.advanceTimeBy(1.hours)
            app.answers.done(app.dentistReminder())
            val startedAt = testScheduler.currentTime

            val result = app.background.run()

            assertEquals(BackgroundResult.RETRY, result)
            assertIs<Action.MarkDone>(app.queued().single(), "still queued for the next run")
            assertTrue(
                testScheduler.currentTime - startedAt < 10.minutes.inWholeMilliseconds,
                "the run ends within WorkManager's 10 minutes instead of waiting out the send backoff",
            )
        }

    @Test
    fun `AC-21 a background run whose pull fails asks to be retried`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            app.phone.server.thenPull(pullStatus(HttpStatusCode.ServiceUnavailable))

            val result = app.background.run()

            assertEquals(BackgroundResult.RETRY, result)
        }

    @Test
    fun `AC-21 a background run that breaks on the phone asks to be retried`() =
        storeTest { harness ->
            val driver = FailingDriver(harness.openDriver())
            val app = closedApp(storeWithDentist(SqlDelightStore(driver)))
            val lunch = fixedTask("lunch", MONDAY, 13)
            val changes =
                StoreFixtures.feed(cursor = 2, tasks = listOf(lunch), occurrences = listOf(occurrenceOf(lunch)))
            app.phone.server.thenPull(answerFeed(changes))
            driver.failFromWrite = 1

            val result = app.background.run()

            assertEquals(BackgroundResult.RETRY, result)
        }

    @Test
    fun `AC-21 a background run after the session ended on the server is not retried`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()))
            app.phone.server.thenPull(pullStatus(HttpStatusCode.Unauthorized, "unauthorized"))

            val result = app.background.run()

            assertEquals(BackgroundResult.SUCCESS, result)
        }

    @Test
    fun `AC-21 a background run while signed out talks to no server`() =
        storeTest { harness ->
            val app = closedApp(storeWithDentist(harness.openStore()), signedIn = false)

            val result = app.background.run()

            assertEquals(BackgroundResult.SUCCESS, result)
            assertEquals(emptyList(), app.phone.server.log)
            assertEquals(emptyList(), app.phone.server.otherRequests)
        }
}
