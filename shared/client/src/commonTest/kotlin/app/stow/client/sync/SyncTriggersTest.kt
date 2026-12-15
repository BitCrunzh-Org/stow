package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * T-9 sync triggers (plan 003 "sync/SyncEngine.kt"; spec 003 AC-15): the app
 * syncs (send, then pull) on app start, on coming to the foreground, on
 * pull-to-refresh, when the network comes back, after every local change,
 * and every 5 minutes while the app is open. The platform hooks that call
 * these are not part of T-9; here the triggers are called by hand on virtual
 * time, so no test sleeps.
 *
 * Required API (named here, the plan gives none):
 * - `val SYNC_INTERVAL: Duration = 5.minutes`.
 * - `fun start(scope: CoroutineScope): Job` — app start: loads the shown plan
 *   from the store, syncs at once, and then every [SYNC_INTERVAL] while the
 *   app is in the foreground. Everything runs in [scope]; cancelling the job
 *   (app closed) stops it. Syncs never overlap, and a trigger that arrives
 *   during a sync is not lost.
 * - `fun onForeground()` — sync at once and run the timer again.
 * - `fun onBackground()` — the timer stops.
 * - `fun onNetworkBack()` and `fun refresh()` (pull-to-refresh) — sync at once.
 * - `suspend fun enqueue(action: Action): Action` — a local change through
 *   the queue (AC-13); while started it also starts a sync, and an action
 *   held for Undo is sent once its hold has passed.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen is virtual time 0;
 * the phone has Monday's plan from 08:00 (cursor 10).
 */
class SyncTriggersTest {
    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    private val edit = Action.EditTask("", task("task-laundry", title = "Tøjvask"))

    @Test
    fun `AC-15 on app start pulls at once`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())

            phone.engine.start(backgroundScope)
            runCurrent()

            assertEquals(listOf(0L), phone.server.pullTimes)
            assertEquals(listOf<Long?>(10), phone.server.pulledSince)
        }

    @Test
    fun `AC-15 on app start shows the stored plan while the pull waits for the server`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(pullAfter(CompletableDeferred()))

            phone.engine.start(backgroundScope)
            runCurrent()

            val shown = phone.engine.plan.value
            assertEquals(setOf("task-laundry", "task-dentist"), shown?.tasks?.map { it.id }?.toSet())
            assertEquals(1, phone.server.pullsInFlight)
        }

    @Test
    fun `AC-15 pulls every 5 minutes while the app is open`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())

            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(10.minutes)
            runCurrent()

            assertEquals(5.minutes, SYNC_INTERVAL)
            val expected = listOf(0.minutes, 5.minutes, 10.minutes).map { it.inWholeMilliseconds }
            assertEquals(expected, phone.server.pullTimes)
        }

    @Test
    fun `AC-15 does not pull on the timer while the app is in the background`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(1.minutes)

            phone.engine.onBackground()
            advanceTimeBy(20.minutes)
            runCurrent()

            assertEquals(listOf(0L), phone.server.pullTimes)
        }

    @Test
    fun `AC-15 pulls at once on coming to the foreground`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(1.minutes)
            phone.engine.onBackground()
            advanceTimeBy(20.minutes)

            phone.engine.onForeground()
            runCurrent()

            assertEquals(listOf(0L, 21.minutes.inWholeMilliseconds), phone.server.pullTimes)
        }

    @Test
    fun `AC-15 the 5-minute timer runs again after coming to the foreground`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(1.minutes)
            phone.engine.onBackground()
            advanceTimeBy(20.minutes)
            phone.engine.onForeground()
            runCurrent()

            advanceTimeBy(5.minutes)
            runCurrent()

            assertEquals(26.minutes.inWholeMilliseconds, phone.server.pullTimes.last())
        }

    @Test
    fun `AC-15 stops pulling when the app is closed`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val running = phone.engine.start(backgroundScope)
            runCurrent()

            running.cancel()
            advanceTimeBy(20.minutes)
            runCurrent()

            assertEquals(listOf(0L), phone.server.pullTimes)
        }

    @Test
    fun `AC-15 pulls at once when the network comes back`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(pullConnectionLost)
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(30.seconds)

            phone.engine.onNetworkBack()
            runCurrent()

            assertEquals(30.seconds.inWholeMilliseconds, phone.server.pullTimes.last())
            assertEquals(SYNC_START + 30.seconds, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 pulls at once on pull-to-refresh`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(2.minutes)

            phone.engine.refresh()
            runCurrent()

            assertEquals(listOf(0L, 2.minutes.inWholeMilliseconds), phone.server.pullTimes)
        }

    @Test
    fun `AC-15 a local change while the app is open is sent at once and followed by a pull`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(1.minutes)

            val made = phone.engine.enqueue(edit)
            runCurrent()

            assertEquals(listOf(made.clientActionId), phone.server.sentIds)
            assertEquals(
                1.minutes.inWholeMilliseconds,
                phone.server.batches
                    .single()
                    .atMillis,
            )
            assertEquals(listOf(PULLED, SENT, PULLED), phone.server.log)
        }

    @Test
    fun `AC-15 a Done held for Undo is sent once its hold has passed without waiting for the timer`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(1.minutes)

            val made = phone.engine.enqueue(Action.MarkDone("", "task-laundry", MONDAY))
            runCurrent()
            assertEquals(emptyList(), phone.server.sentIds, "nothing is sent during the hold")
            advanceTimeBy(UNDO_HOLD + 1.seconds)
            runCurrent()

            assertEquals(listOf(made.clientActionId), phone.server.sentIds)
            val sentAt =
                phone.server.batches
                    .single()
                    .atMillis
            assertTrue(sentAt >= (1.minutes + UNDO_HOLD).inWholeMilliseconds, "not before the hold ends")
            assertEquals(PULLED, phone.server.log.last(), "a pull follows the send")
        }

    @Test
    fun `AC-15 two triggers at the same time never pull at the same time`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val gate = CompletableDeferred<Unit>()
            phone.server.thenPull(pullAfter(gate))
            phone.engine.start(backgroundScope)
            runCurrent()

            phone.engine.refresh()
            phone.engine.onNetworkBack()
            phone.engine.onForeground()
            runCurrent()
            assertEquals(1, phone.server.pulls.size, "the other triggers wait for the running sync")
            gate.complete(Unit)
            runCurrent()

            assertEquals(1, phone.server.mostPullsInFlight)
        }

    @Test
    fun `AC-15 a trigger that comes during a sync still gets its own sync afterwards`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val gate = CompletableDeferred<Unit>()
            phone.server.thenPull(pullAfter(gate))
            phone.engine.start(backgroundScope)
            runCurrent()

            val made = phone.engine.enqueue(edit)
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertEquals(listOf(made.clientActionId), phone.server.sentIds)
            assertEquals(listOf(PULLED, SENT, PULLED), phone.server.log)
            assertEquals(emptyList(), phone.queuedIds())
        }
}
