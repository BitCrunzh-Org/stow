package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.LocalStore
import app.stow.client.store.SqlDelightStore
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * T-6 action queue (plan 003 "sync/ActionQueue.kt"): every change becomes an
 * action with a new unique id that is stored before anything else sees it
 * (AC-13), kept in the order it was made (AC-14), and Done, Skip and Delete
 * wait 5 seconds so Undo can take them back before the server sees them, also
 * across an app restart (AC-39).
 *
 * Required API (from the plan):
 * - `ActionQueue(store: LocalStore, clock: kotlin.time.Clock)`
 * - `suspend fun enqueue(action: Action): Action` — stores [action] under a
 *   fresh `Uuid.random()` id (the id the caller passed is not used) and
 *   returns the action as stored.
 * - `suspend fun due(): List<PendingAction>` — the stored actions that may be
 *   sent at the clock's now, in order, stopping at the first one that must
 *   still wait.
 * - `suspend fun cancel(clientActionId: String): Boolean` — Undo: true and
 *   the action is gone while its hold lasts; false otherwise.
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class ActionQueueTest {
    /** Monday 14 December 2026, 10:00 in Copenhagen. */
    private val start: Instant = Instant.parse("2026-12-14T09:00:00Z")

    /** The id callers put in before the queue gives the action its own. */
    private val placeholder = ""

    private val done = Action.MarkDone(placeholder, "task-laundry", MONDAY)
    private val skipped = Action.MarkSkipped(placeholder, "task-gym", MONDAY)
    private val deleted = Action.DeleteTask(placeholder, "task-old")
    private val edited = Action.EditTask(placeholder, task("task-laundry", title = "Vasketøj og tørretumbler"))
    private val postponed = Action.PostponeReminder(placeholder, "task-dentist", TUESDAY, minutes = 30)

    private val notHeld: List<Action> =
        listOf(
            Action.AddTask(placeholder, task("task-new")),
            edited,
            postponed,
            Action.MoveByHand(placeholder, "task-laundry", MONDAY, toDate = WEDNESDAY, toTime = LocalTime(9, 0)),
            Action.Unanchor(placeholder, "task-dentist"),
            Action.PushRestOfToday(placeholder, MONDAY),
            Action.UndoMoves(placeholder, listOf(1L, 2L)),
            Action.ReplanExpired(placeholder, "task-gym", MONDAY),
            Action.UpdatePlanSettings(placeholder, settings(timeZone = "Europe/Oslo")),
            Action.EditOccurrence(placeholder, "task-laundry", MONDAY, title = "Vasketøj og håndklæder", energy = 3),
            // T-42 (AC-39a): taking a tick back is not held.
            Action.UnmarkDone(placeholder, "task-laundry", MONDAY),
        )

    private val uuidPattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    private class TestClock(
        var now: Instant,
    ) : Clock {
        override fun now(): Instant = now

        fun advance(by: Duration) {
            now += by
        }
    }

    private suspend fun LocalStore.queuedActions(): List<Action> = pendingActions().map { it.action }

    // AC-13: new unique ids, stored first

    @Test
    fun `AC-13 every enqueued action gets a new unique UUID as its clientActionId`() =
        storeTest { harness ->
            val queue = ActionQueue(harness.openStore(), TestClock(start))

            val ids = listOf(done, edited, postponed, skipped).map { queue.enqueue(it).clientActionId }

            assertEquals(ids.size, ids.toSet().size, "ids must be unique: $ids")
            ids.forEach { id ->
                assertTrue(uuidPattern.matches(id.lowercase()), "not a UUID: '$id'")
            }
        }

    @Test
    fun `AC-13 the same change made twice becomes two actions with different ids`() =
        storeTest { harness ->
            val store = harness.openStore()
            val queue = ActionQueue(store, TestClock(start))

            val first = queue.enqueue(postponed)
            val second = queue.enqueue(postponed)

            assertNotEquals(first.clientActionId, second.clientActionId)
            assertEquals(listOf(first, second), store.queuedActions())
        }

    @Test
    fun `AC-13 the queued action keeps everything the user changed except the id`() =
        storeTest { harness ->
            val queue = ActionQueue(harness.openStore(), TestClock(start))

            val queued = queue.enqueue(edited)

            assertEquals(edited.copy(clientActionId = queued.clientActionId), queued)
        }

    @Test
    fun `AC-13 an action is in the store when enqueue returns`() =
        storeTest { harness ->
            val store = harness.openStore()
            val queue = ActionQueue(store, TestClock(start))

            val queued = queue.enqueue(edited)

            assertEquals(listOf(queued), store.queuedActions())
        }

    @Test
    fun `AC-13 an enqueued action is still there after the app is closed at once`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val queued = ActionQueue(SqlDelightStore(driver), TestClock(start)).enqueue(done)
            driver.close()

            val reopened = harness.openStore()

            assertEquals(listOf(queued), reopened.queuedActions())
        }

    // AC-14: order

    @Test
    fun `AC-14 actions are kept and become due in the order they were made`() =
        storeTest { harness ->
            val store = harness.openStore()
            val clock = TestClock(start)
            val queue = ActionQueue(store, clock)

            val made = mutableListOf<Action>()
            made += queue.enqueue(edited)
            clock.advance(1.seconds)
            made += queue.enqueue(done)
            clock.advance(1.seconds)
            made += queue.enqueue(postponed)
            clock.advance(1.seconds)
            made += queue.enqueue(deleted)

            assertEquals(made, store.queuedActions())
            clock.advance(10.seconds)
            assertEquals(made, queue.due().map { it.action })
        }

    @Test
    fun `AC-14 an action made after a held Done is not due before the Done`() =
        storeTest { harness ->
            val clock = TestClock(start)
            val queue = ActionQueue(harness.openStore(), clock)

            val markedDone = queue.enqueue(done)
            clock.advance(1.seconds)
            val edit = queue.enqueue(edited)

            clock.advance(2.seconds)
            assertEquals(emptyList(), queue.due().map { it.action }, "the edit must wait for the Done before it")

            clock.advance(2.seconds)
            assertEquals(listOf(markedDone, edit), queue.due().map { it.action })
        }

    @Test
    fun `AC-14 a later Skip keeps its own hold while an earlier Done is due`() =
        storeTest { harness ->
            val clock = TestClock(start)
            val queue = ActionQueue(harness.openStore(), clock)

            val markedDone = queue.enqueue(done)
            clock.advance(3.seconds)
            val markedSkipped = queue.enqueue(skipped)
            clock.advance(2.seconds)

            assertEquals(listOf(markedDone), queue.due().map { it.action })

            clock.advance(3.seconds)
            assertEquals(listOf(markedDone, markedSkipped), queue.due().map { it.action })
        }

    @Test
    fun `AC-14 an action waiting to be sent again holds back the actions after it`() =
        storeTest { harness ->
            val store = harness.openStore()
            val clock = TestClock(start)
            val queue = ActionQueue(store, clock)

            val first = queue.enqueue(edited)
            val second = queue.enqueue(postponed)
            store.recordAttempt(first.clientActionId, nextTry = start + 4.seconds)

            assertEquals(emptyList(), queue.due().map { it.action })

            clock.advance(4.seconds)
            assertEquals(listOf(first, second), queue.due().map { it.action })
        }

    // AC-14 and AC-15: the network comes back during a backoff

    @Test
    fun `AC-15 when the network comes back an action that failed to send is due at once before its next try`() =
        storeTest { harness ->
            val store = harness.openStore()
            val queue = ActionQueue(store, TestClock(start))
            val first = queue.enqueue(edited)
            val second = queue.enqueue(postponed)
            store.recordAttempt(first.clientActionId, nextTry = start + 4.seconds)

            val due = queue.due(retryNow = true)

            assertEquals(listOf(first, second), due.map { it.action })
        }

    @Test
    fun `AC-14 without the network coming back an action that failed to send waits for its next try`() =
        storeTest { harness ->
            val store = harness.openStore()
            val queue = ActionQueue(store, TestClock(start))
            val first = queue.enqueue(edited)
            queue.enqueue(postponed)
            store.recordAttempt(first.clientActionId, nextTry = start + 4.seconds)

            assertEquals(emptyList(), queue.due(retryNow = false))
            assertEquals(emptyList(), queue.due())
        }

    @Test
    fun `AC-39 when the network comes back a Done still held for Undo is not due`() =
        storeTest { harness ->
            val queue = ActionQueue(harness.openStore(), TestClock(start))
            queue.enqueue(done)

            assertEquals(emptyList(), queue.due(retryNow = true))
        }

    @Test
    fun `AC-39 when the network comes back the failed actions are due but not a Done held for Undo after them`() =
        storeTest { harness ->
            val store = harness.openStore()
            val queue = ActionQueue(store, TestClock(start))
            val failed = queue.enqueue(edited)
            store.recordAttempt(failed.clientActionId, nextTry = start + 4.seconds)
            queue.enqueue(done)
            val afterDone = queue.enqueue(postponed)

            val due = queue.due(retryNow = true).map { it.action }

            assertEquals(listOf(failed), due)
            assertFalse(afterDone in due, "nothing made after the held Done is sent before it")
        }

    // AC-39: the 5-second hold

    @Test
    fun `AC-39 Done Skip and Delete may not be sent until 5 seconds after they were made`() =
        storeTest { harness ->
            val store = harness.openStore()
            val queue = ActionQueue(store, TestClock(start))

            queue.enqueue(done)
            queue.enqueue(skipped)
            queue.enqueue(deleted)

            assertEquals(List(3) { start + 5.seconds }, store.pendingActions().map { it.notBefore })
        }

    @Test
    fun `AC-39 a held Done is not due before 5 seconds have passed`() =
        storeTest { harness ->
            val clock = TestClock(start)
            val queue = ActionQueue(harness.openStore(), clock)

            queue.enqueue(done)

            assertEquals(emptyList(), queue.due())
            clock.advance(5.seconds - 1.milliseconds)
            assertEquals(emptyList(), queue.due())
        }

    @Test
    fun `AC-39 a held Delete is due exactly 5 seconds after it was made`() =
        storeTest { harness ->
            val clock = TestClock(start)
            val queue = ActionQueue(harness.openStore(), clock)

            val queued = queue.enqueue(deleted)
            clock.advance(5.seconds)

            assertEquals(listOf(queued), queue.due().map { it.action })
        }

    @Test
    fun `AC-13 every other change may be sent at once`() =
        storeTest { harness ->
            val store = harness.openStore()
            val queue = ActionQueue(store, TestClock(start))

            val queued = notHeld.map { queue.enqueue(it) }

            assertEquals(List(notHeld.size) { start }, store.pendingActions().map { it.notBefore })
            assertEquals(queued, queue.due().map { it.action })
        }

    // AC-39: Undo

    @Test
    fun `AC-39 Undo within 5 seconds takes the Done back so it is never due`() =
        storeTest { harness ->
            val store = harness.openStore()
            val clock = TestClock(start)
            val queue = ActionQueue(store, clock)

            val queued = queue.enqueue(done)
            clock.advance(4.seconds)

            assertTrue(queue.cancel(queued.clientActionId))
            assertEquals(emptyList(), store.pendingActions())
            clock.advance(1.seconds)
            assertEquals(emptyList(), queue.due())
            clock.advance(1.seconds)
            assertEquals(emptyList(), queue.due())
        }

    @Test
    fun `AC-39 Undo takes back only that action and keeps the rest in order`() =
        storeTest { harness ->
            val store = harness.openStore()
            val clock = TestClock(start)
            val queue = ActionQueue(store, clock)

            val before = queue.enqueue(edited)
            val markedSkipped = queue.enqueue(skipped)
            val after = queue.enqueue(postponed)
            clock.advance(2.seconds)

            assertTrue(queue.cancel(markedSkipped.clientActionId))

            assertEquals(listOf(before, after), store.queuedActions())
            assertEquals(listOf(before, after), queue.due().map { it.action })
        }

    @Test
    fun `AC-39 Undo after 5 seconds is not possible and the Skip stays due`() =
        storeTest { harness ->
            val clock = TestClock(start)
            val queue = ActionQueue(harness.openStore(), clock)

            val queued = queue.enqueue(skipped)
            clock.advance(5.seconds)

            assertFalse(queue.cancel(queued.clientActionId))
            assertEquals(listOf(queued), queue.due().map { it.action })
        }

    @Test
    fun `AC-39 Undo of an action that is not in the queue is not possible`() =
        storeTest { harness ->
            val queue = ActionQueue(harness.openStore(), TestClock(start))

            assertFalse(queue.cancel("00000000-0000-4000-8000-000000000000"))
        }

    @Test
    fun `AC-39 a second Undo of the same Delete is not possible`() =
        storeTest { harness ->
            val queue = ActionQueue(harness.openStore(), TestClock(start))

            val queued = queue.enqueue(deleted)

            assertTrue(queue.cancel(queued.clientActionId))
            assertFalse(queue.cancel(queued.clientActionId))
        }

    // AC-39: across a restart

    @Test
    fun `AC-39 a Done stays held after a restart until 5 seconds after it was made`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val queued = ActionQueue(SqlDelightStore(driver), TestClock(start)).enqueue(done)
            driver.close()

            val clock = TestClock(start + 3.seconds)
            val reopened = ActionQueue(harness.openStore(), clock)

            assertEquals(emptyList(), reopened.due())
            clock.advance(2.seconds)
            assertEquals(listOf(queued), reopened.due().map { it.action })
        }

    @Test
    fun `AC-39 Undo still works after a restart while the hold lasts`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val queued = ActionQueue(SqlDelightStore(driver), TestClock(start)).enqueue(skipped)
            driver.close()

            val store = harness.openStore()
            val clock = TestClock(start + 3.seconds)
            val reopened = ActionQueue(store, clock)

            assertTrue(reopened.cancel(queued.clientActionId))
            clock.advance(5.seconds)
            assertEquals(emptyList(), reopened.due())
            assertEquals(emptyList(), store.pendingActions())
        }

    @Test
    fun `AC-39 Undo after a restart that came later than 5 seconds is not possible`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val queued = ActionQueue(SqlDelightStore(driver), TestClock(start)).enqueue(deleted)
            driver.close()

            val reopened = ActionQueue(harness.openStore(), TestClock(start + 60.seconds))

            assertFalse(reopened.cancel(queued.clientActionId))
            assertEquals(listOf(queued), reopened.due().map { it.action })
        }
}
