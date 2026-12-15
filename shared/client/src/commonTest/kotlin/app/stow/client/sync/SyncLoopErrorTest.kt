package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ChangeFeed
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * T-9 the sync loop started by `start()` keeps running after one sync round
 * fails with an exception from the store or the API (spec 003 AC-15: the
 * app pulls "every 5 minutes while the app is open" and on every trigger;
 * AC-14: the queue is sent again with the same ids). A broken round is lost,
 * but the next trigger or timer syncs as usual.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen is virtual time 0;
 * the phone has Monday's plan from 08:00 (cursor 10).
 */
class SyncLoopErrorTest {
    /** A store whose next [LocalStore.applyFeed] throws once [failNextApplyFeed] is set. */
    private class StoreFailingOnce(
        private val inner: LocalStore,
    ) : LocalStore by inner {
        var failNextApplyFeed = false

        override suspend fun applyFeed(
            feed: ChangeFeed,
            kind: FeedKind,
            pulledAt: Instant,
        ) {
            if (failNextApplyFeed) {
                failNextApplyFeed = false
                error("disk full")
            }
            inner.applyFeed(feed, kind, pulledAt)
        }
    }

    /**
     * A store that cannot record that the server applied an action: the
     * first [failures] calls of [LocalStore.markApplied] throw, so the action
     * stays queued and due. The limit only keeps a looping engine from
     * running forever in the test.
     */
    private class StoreFailingToMarkApplied(
        private val inner: LocalStore,
        private var failures: Int,
    ) : LocalStore by inner {
        override suspend fun markApplied(clientActionId: String) {
            if (failures > 0) {
                failures--
                error("disk full")
            }
            inner.markApplied(clientActionId)
        }
    }

    /** The API answer cannot be handled: something other than a network error is thrown. */
    private val pullBlowsUp: PullReply = { error("unexpected answer") }
    private val sendBlowsUp: Reply = { error("unexpected answer") }

    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    private suspend fun TestScope.phoneWithStoreFailingOnce(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        val failing = StoreFailingOnce(store).apply { failNextApplyFeed = true }
        return Phone(failing, FakeActionsServer(testScheduler), testScheduler)
    }

    @Test
    fun `AC-15 the 5-minute timer still pulls after the store failed to save a pull`() =
        storeTest { harness ->
            val phone = phoneWithStoreFailingOnce(harness.openStore())

            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(5.minutes)
            runCurrent()

            assertEquals(listOf(0L, 5.minutes.inWholeMilliseconds), phone.server.pullTimes)
            assertEquals(SYNC_START + 5.minutes, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 pull-to-refresh still pulls after the store failed to save a pull`() =
        storeTest { harness ->
            val phone = phoneWithStoreFailingOnce(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(1.minutes)

            phone.engine.refresh()
            runCurrent()

            assertEquals(listOf(0L, 1.minutes.inWholeMilliseconds), phone.server.pullTimes)
            assertEquals(SYNC_START + 1.minutes, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 the 5-minute timer still pulls after the API threw during a pull`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(pullBlowsUp)

            phone.engine.start(backgroundScope)
            runCurrent()
            advanceTimeBy(5.minutes)
            runCurrent()

            assertEquals(listOf(0L, 5.minutes.inWholeMilliseconds), phone.server.pullTimes)
            assertEquals(SYNC_START + 5.minutes, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-14 a change whose send threw is sent again with the same id by the next sync`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            phone.server.thenReply(sendBlowsUp)
            val made = phone.engine.enqueue(Action.EditTask("", task("task-laundry", title = "Tøjvask")))
            runCurrent()

            advanceTimeBy(5.minutes)
            runCurrent()

            assertEquals(listOf(made.clientActionId, made.clientActionId), phone.server.sentIds)
            assertEquals(emptyList(), phone.queuedIds())
        }

    // Reviewer finding on PR 93: a round that throws while a queued action is
    // already due must not be followed by the next round at once (a spin).

    /** Sends that throw before the phone gives up looping in the test: far more than 10 minutes of backoff. */
    private val manyFailures = 40

    private val laundry get() = Action.EditTask("", task("task-laundry", title = "Tøjvask"))

    /** Started at virtual time 0 with every send blowing up [manyFailures] times; one change queued and tried. */
    private suspend fun TestScope.phoneWhoseSendsKeepThrowing(store: LocalStore): Phone {
        val phone = phone(store)
        phone.server.thenReply(*Array(manyFailures) { sendBlowsUp })
        phone.engine.start(backgroundScope)
        runCurrent()
        phone.engine.enqueue(laundry)
        runCurrent()
        return phone
    }

    /** Started at virtual time 0 with a store that cannot record applied actions; one change queued and tried. */
    private suspend fun TestScope.phoneWhoseStoreKeepsThrowing(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        val failing = StoreFailingToMarkApplied(store, manyFailures)
        val phone = Phone(failing, FakeActionsServer(testScheduler), testScheduler)
        phone.engine.start(backgroundScope)
        runCurrent()
        phone.engine.enqueue(laundry)
        runCurrent()
        return phone
    }

    private fun Phone.sendTimes(): List<Long> = server.batches.map { it.atMillis }

    private fun List<Long>.gaps(): List<Duration> = zipWithNext { a, b -> (b - a).milliseconds }

    @Test
    fun `AC-15 after a send round that threw the loop waits at least the first backoff before trying again`() =
        storeTest { harness ->
            val phone = phoneWhoseSendsKeepThrowing(harness.openStore())

            assertEquals(listOf(0L), phone.sendTimes(), "no round may follow the thrown one at once")
            advanceTimeBy(FIRST_BACKOFF - 1.milliseconds)
            runCurrent()
            assertEquals(listOf(0L), phone.sendTimes(), "no round before the first backoff of $FIRST_BACKOFF")
            advanceTimeBy(1.milliseconds)
            runCurrent()

            assertEquals(listOf(0L, FIRST_BACKOFF.inWholeMilliseconds), phone.sendTimes())
        }

    @Test
    fun `AC-15 after a round where the store threw the loop waits at least the first backoff before trying again`() =
        storeTest { harness ->
            val phone = phoneWhoseStoreKeepsThrowing(harness.openStore())

            assertEquals(listOf(0L), phone.sendTimes(), "no round may follow the thrown one at once")
            advanceTimeBy(FIRST_BACKOFF - 1.milliseconds)
            runCurrent()

            assertEquals(listOf(0L), phone.sendTimes(), "no round before the first backoff of $FIRST_BACKOFF")
        }

    @Test
    fun `AC-15 rounds that keep throwing are retried with a growing wait of at most 5 minutes`() =
        storeTest { harness ->
            val phone = phoneWhoseSendsKeepThrowing(harness.openStore())

            advanceTimeBy(10.minutes)
            runCurrent()

            val times = phone.sendTimes()
            val gaps = times.gaps()
            // 2 s doubling to 5 min: rounds at 0, 2, 6, 14, 30, 62, 126, 254 and 510 seconds.
            assertTrue(times.size in 2..12, "rounds in 10 minutes: ${times.size} at $times")
            assertTrue(gaps.all { it >= FIRST_BACKOFF }, "every wait at least $FIRST_BACKOFF: $gaps")
            assertTrue(gaps.all { it <= MAX_BACKOFF }, "every wait at most $MAX_BACKOFF: $gaps")
            assertEquals(gaps.sorted(), gaps, "the wait never gets shorter while rounds keep throwing")
        }

    @Test
    fun `AC-15 rounds where the store keeps throwing are bounded in 10 minutes`() =
        storeTest { harness ->
            val phone = phoneWhoseStoreKeepsThrowing(harness.openStore())

            advanceTimeBy(10.minutes)
            runCurrent()

            val times = phone.sendTimes()
            assertTrue(times.size in 2..12, "rounds in 10 minutes: ${times.size} at $times")
            assertTrue(times.gaps().all { it >= FIRST_BACKOFF }, "every wait at least $FIRST_BACKOFF: ${times.gaps()}")
        }

    @Test
    fun `AC-15 pull-to-refresh starts a round at once while the loop waits after a thrown round`() =
        storeTest { harness ->
            val phone = phoneWhoseSendsKeepThrowing(harness.openStore())
            advanceTimeBy(1.seconds)

            phone.engine.refresh()
            runCurrent()

            assertEquals(listOf(0L, 1.seconds.inWholeMilliseconds), phone.sendTimes())
        }

    @Test
    fun `AC-15 the network coming back starts a round at once while the loop waits after a thrown round`() =
        storeTest { harness ->
            val phone = phoneWhoseSendsKeepThrowing(harness.openStore())
            advanceTimeBy(1.seconds)

            phone.engine.onNetworkBack()
            runCurrent()

            assertEquals(listOf(0L, 1.seconds.inWholeMilliseconds), phone.sendTimes())
        }
}
