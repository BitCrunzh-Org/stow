package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.minutes

/**
 * T-8 follow-up (review note on PR 113; spec 003 AC-14 and AC-29): once a batch has been handed to
 * `POST /api/actions`, the server may have it, even when the send is cancelled before the answer arrives (the app
 * goes to the background, the sync loop stops). Such a cancelled send counts as a send attempt: the push in it
 * can no longer be taken back (AC-29 then sends `UndoMoves` instead), and it stays in the queue and is sent again
 * later with the same id, which the server applies once (AC-14).
 *
 * Required behaviour (how is the implementer's choice, for example recording the attempt in a non-cancellable
 * block before releasing the claim): after cancelling a send that is waiting for the server,
 * `ActionQueue.takeBack` and `SyncEngine.takeBack` return false for the actions in that batch and leave them
 * queued, and a later `sendDue` sends them again with the same ids.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen, Monday's plan; Kim pushes the rest of the day.
 */
class SyncEngineCancelledSendTest {
    private val push = Action.PushRestOfToday("", MONDAY)

    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    /** Queues the push, starts sending it, and cancels the send while the server has not answered. */
    private suspend fun TestScope.pushCancelledWhileSending(phone: Phone): String {
        val pushed = phone.queue.enqueue(push).clientActionId
        phone.server.thenReply(applyAllAfter(CompletableDeferred()))
        val sending = backgroundScope.launch { phone.engine.sendDue() }
        runCurrent()
        assertEquals(listOf(listOf(pushed)), phone.server.batches.map { it.ids }, "the push reached the server")
        sending.cancel()
        runCurrent()
        return pushed
    }

    @Test
    fun `AC-29 a push whose send was cancelled while waiting for the server is not taken back`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val pushed = pushCancelledWhileSending(phone)

            assertFalse(phone.queue.takeBack(pushed), "the server may already have the push")
            assertEquals(listOf(pushed), phone.queuedIds())
        }

    @Test
    fun `AC-29 the engine does not take back a push whose send was cancelled`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val pushed = pushCancelledWhileSending(phone)

            assertFalse(phone.engine.takeBack(pushed), "the server may already have the push")
            assertEquals(listOf(pushed), phone.queuedIds())
        }

    @Test
    fun `AC-14 a push whose send was cancelled is sent again later with the same id`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val pushed = pushCancelledWhileSending(phone)
            phone.queue.takeBack(pushed)

            advanceTimeBy(6.minutes)
            phone.engine.sendDue()

            assertEquals(listOf(pushed, pushed), phone.server.sentIds)
            assertEquals(emptyList(), phone.queuedIds())
        }
}
