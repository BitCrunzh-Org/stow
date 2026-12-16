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
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * T-21 taking back a push that has not been sent (spec 003 AC-29: "if the
 * push has not been sent yet it is taken out of the queue"). A push is not
 * held for Undo like Done, so `cancel` (AC-39) does not take it back.
 *
 * Required API (names chosen here):
 * - `ActionQueue.takeBack(clientActionId: String): Boolean`: removes the
 *   unsent action at once, held or not, and returns true. False for an
 *   unknown action, one already taken back, one the server applied, and one
 *   with a recorded send attempt (the server may have it).
 * - `SyncEngine.takeBack(clientActionId: String): Boolean`: the same, taking
 *   turns with sending (an action in a batch on its way is never taken back),
 *   and the shown plan drops the action at once.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen, Monday's plan with
 * plan settings (laundry today, the Anchored dentist on Tuesday).
 */
class ActionQueueTakeBackTest {
    private val push = Action.PushRestOfToday("", MONDAY)
    private val edit = Action.EditTask("", task("task-laundry", title = "Tøjvask"))

    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    @Test
    fun `AC-29 takes an unsent push out of the queue at once, without an Undo hold`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val queued = phone.queue.enqueue(push)

            assertTrue(phone.queue.takeBack(queued.clientActionId))
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-29 taking back the push leaves the other queued actions in order`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val first = phone.queue.enqueue(edit)
            val pushed = phone.queue.enqueue(push)
            val last = phone.queue.enqueue(edit)

            phone.queue.takeBack(pushed.clientActionId)

            assertEquals(listOf(first.clientActionId, last.clientActionId), phone.queuedIds())
        }

    @Test
    fun `AC-29 an unknown push or one already taken back cannot be taken back`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val queued = phone.queue.enqueue(push)
            phone.queue.takeBack(queued.clientActionId)

            assertFalse(phone.queue.takeBack(queued.clientActionId))
            assertFalse(phone.queue.takeBack("no-such-action"))
        }

    @Test
    fun `AC-29 a push the server applied is not taken back and stays applied`() =
        storeTest { harness ->
            val store = harness.openStore()
            val phone = phone(store)
            val queued = phone.queue.enqueue(push)
            store.markApplied(queued.clientActionId)

            assertFalse(phone.queue.takeBack(queued.clientActionId))
            assertEquals(listOf(queued.clientActionId), store.appliedActions().map { it.action.clientActionId })
        }

    @Test
    fun `AC-29 a push that was already tried is not taken back, since the server may have it`() =
        storeTest { harness ->
            val store = harness.openStore()
            val phone = phone(store)
            val queued = phone.queue.enqueue(push)
            store.recordAttempt(queued.clientActionId, phone.clock.now() + 1.minutes)

            assertFalse(phone.queue.takeBack(queued.clientActionId))
            assertEquals(listOf(queued.clientActionId), phone.queuedIds())
        }

    @Test
    fun `AC-29 taking the push back through the engine shows the plan without it at once`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.syncNow()
            val before = assertNotNull(phone.engine.plan.value).occurrences
            val queued = phone.engine.enqueue(push)

            assertTrue(phone.engine.takeBack(queued.clientActionId))
            assertEquals(before, assertNotNull(phone.engine.plan.value).occurrences)
        }
}
