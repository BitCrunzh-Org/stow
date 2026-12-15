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
import kotlin.time.Duration.Companion.minutes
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
}
