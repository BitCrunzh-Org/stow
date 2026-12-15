package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.EntityKind
import app.stow.api.RejectReason
import app.stow.api.Tombstone
import app.stow.client.store.ActionKind
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.assertCopyEquals
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-9 sync, the pulling half (plan 003 "sync/SyncEngine.kt"; spec 003 AC-15):
 * `GET /api/changes` with the stored cursor, the full plan without one, and
 * the full plan again after `400 invalid_cursor`; `syncNow()` sends and then
 * pulls.
 *
 * Required API (from the plan, named here for T-9):
 * - `SyncEngine(store, queue, api, clock, listeners: PlanListeners = PlanListeners())`.
 * - `suspend fun pull(): PullOutcome` — one pull: with the stored cursor as
 *   `since` (none: the full plan, stored as a snapshot); the answer is stored
 *   with `LocalStore.applyFeed` (one transaction), with the clock's now as
 *   the last pull time. On `400 invalid_cursor` it pulls the full plan at once
 *   and replaces the copy. Any other failure changes nothing in the store.
 * - `enum class PullOutcome { PULLED, UNAUTHORIZED, FAILED }`.
 * - `suspend fun syncNow(): PullOutcome` — `sendDue()`, then `pull()`; after
 *   a 401 from sending it does not pull and gives `UNAUTHORIZED`.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; the phone has
 * Monday's plan from 08:00 (laundry and the dentist, cursor 10) unless a test
 * says it starts empty.
 */
class SyncEnginePullTest {
    private fun TestScope.phone(store: LocalStore): Phone {
        val server = FakeActionsServer(testScheduler)
        return Phone(store, server, testScheduler)
    }

    /** A phone that pulled Monday's plan at 08:00. */
    private suspend fun TestScope.phoneWithMondayPlan(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return phone(store)
    }

    private val gym = task("task-gym", title = "Træning")
    private val renamedLaundry = task("task-laundry", title = "Tøjvask")

    // Full plan without a cursor

    @Test
    fun `AC-15 without a cursor pulls the full plan and stores it with its cursor`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(answerFeed(mondaySnapshot))

            val outcome = phone.engine.pull()

            assertEquals(PullOutcome.PULLED, outcome)
            assertEquals(listOf<Long?>(null), phone.server.pulledSince, "no since parameter without a cursor")
            assertCopyEquals(mondaySnapshot, phone.store.serverCopy())
            assertEquals(10, phone.store.syncState().cursor)
        }

    @Test
    fun `AC-15 a pull stores the time it was made as the last pull time`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(answerFeed(mondaySnapshot))

            phone.engine.pull()

            assertEquals(SYNC_START, phone.store.syncState().lastPullAt)
        }

    // Changes after the cursor

    @Test
    fun `AC-15 with a cursor pulls the changes since that cursor`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())

            phone.engine.pull()

            assertEquals(listOf<Long?>(10), phone.server.pulledSince)
        }

    @Test
    fun `AC-15 stores the changes on top of the copy and moves the cursor on`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.server.thenPull(
                answerFeed(
                    feed(
                        cursor = 11,
                        tasks = listOf(gym),
                        occurrences = listOf(occurrence("occ-gym-mon", "task-gym")),
                        tombstones = listOf(Tombstone(EntityKind.OCCURRENCE, "occ-dentist-wed")),
                    ),
                ),
            )

            phone.engine.pull()

            val copy = phone.store.serverCopy()
            assertEquals(setOf("task-laundry", "task-dentist", "task-gym"), copy.tasks.map { it.id }.toSet())
            assertEquals(
                setOf("occ-laundry-mon", "occ-dentist-tue", "occ-gym-mon"),
                copy.occurrences.map { it.id }.toSet(),
            )
            assertEquals(mondaySnapshot.settings, copy.settings, "a feed without settings keeps the stored ones")
            assertEquals(11, phone.store.syncState().cursor)
            assertEquals(SYNC_START, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 the next pull asks from the cursor the last pull stored`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(answerFeed(mondaySnapshot), answerFeed(feed(cursor = 12)))

            phone.engine.pull()
            phone.engine.pull()
            phone.engine.pull()

            assertEquals(listOf(null, 10L, 12L), phone.server.pulledSince)
        }

    @Test
    fun `AC-15 a pull keeps the unsent actions and the notices`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            val made = phone.queue.enqueue(Action.MarkDone("", "task-laundry", MONDAY)).clientActionId
            phone.store.addNotice(RejectReason.TOO_LATE, ActionKind.MARK_DONE, "task-gym", "Træning")
            phone.server.thenPull(answerFeed(feed(cursor = 11, tasks = listOf(gym))))

            phone.engine.pull()

            assertEquals(listOf(made), phone.queuedIds())
            assertEquals(1, phone.store.notices().size)
        }

    // invalid_cursor

    @Test
    fun `AC-15 on invalid_cursor pulls the full plan at once`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.server.thenPull(invalidCursor, answerFeed(feed(cursor = 40, tasks = listOf(gym))))

            val outcome = phone.engine.pull()

            assertEquals(PullOutcome.PULLED, outcome)
            assertEquals(listOf(10L, null), phone.server.pulledSince)
        }

    @Test
    fun `AC-15 on invalid_cursor replaces the whole copy with the full plan`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            val fullPlan =
                feed(
                    cursor = 40,
                    tasks = listOf(gym),
                    occurrences = listOf(occurrence("occ-gym-tue", "task-gym", date = TUESDAY)),
                    settings = settings(energyPerDay = 6),
                )
            phone.server.thenPull(invalidCursor, answerFeed(fullPlan))

            phone.engine.pull()

            assertCopyEquals(fullPlan, phone.store.serverCopy())
            assertEquals(40, phone.store.syncState().cursor)
            assertEquals(SYNC_START, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 on invalid_cursor keeps the unsent actions`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            val made = phone.queue.enqueue(Action.MarkDone("", "task-laundry", MONDAY)).clientActionId
            phone.server.thenPull(invalidCursor, answerFeed(feed(cursor = 40, tasks = listOf(gym))))

            phone.engine.pull()

            assertEquals(listOf(made), phone.queuedIds())
        }

    @Test
    fun `AC-15 another 400 is a failed pull that keeps the copy and asks for no full plan`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.server.thenPull(pullStatus(HttpStatusCode.BadRequest, "invalid_request"))

            val outcome = phone.engine.pull()

            assertEquals(PullOutcome.FAILED, outcome)
            assertEquals(listOf<Long?>(10), phone.server.pulledSince)
            assertCopyEquals(mondaySnapshot, phone.store.serverCopy())
            assertEquals(10, phone.store.syncState().cursor)
        }

    // Failures change nothing

    @Test
    fun `AC-15 a pull without network keeps the copy the cursor and the last pull time`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.server.thenPull(pullConnectionLost)

            val outcome = phone.engine.pull()

            assertEquals(PullOutcome.FAILED, outcome)
            assertCopyEquals(mondaySnapshot, phone.store.serverCopy())
            assertEquals(10, phone.store.syncState().cursor)
            assertEquals(FIRST_PULL, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 a pull answered with a server error keeps the copy the cursor and the last pull time`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.server.thenPull(pullStatus(HttpStatusCode.ServiceUnavailable))

            val outcome = phone.engine.pull()

            assertEquals(PullOutcome.FAILED, outcome)
            assertCopyEquals(mondaySnapshot, phone.store.serverCopy())
            assertEquals(10, phone.store.syncState().cursor)
            assertEquals(FIRST_PULL, phone.store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 a pull answered 401 stops and keeps the copy`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.server.thenPull(pullStatus(HttpStatusCode.Unauthorized, "unauthorized"))

            val outcome = phone.engine.pull()

            assertEquals(PullOutcome.UNAUTHORIZED, outcome)
            assertEquals(1, phone.server.pulls.size, "no full plan is asked for after a 401")
            assertCopyEquals(mondaySnapshot, phone.store.serverCopy())
            assertEquals(10, phone.store.syncState().cursor)
        }

    // syncNow: send, then pull

    @Test
    fun `AC-15 sync now sends the due actions first and then pulls`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            val made = phone.queue.enqueue(Action.MoveByHand("", "task-laundry", MONDAY, WEDNESDAY, null))

            val outcome = phone.engine.syncNow()

            assertEquals(PullOutcome.PULLED, outcome)
            assertEquals(listOf(SENT, PULLED), phone.server.log)
            assertEquals(listOf(made.clientActionId), phone.server.sentIds)
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-15 sync now pulls also when there is nothing to send`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())

            val outcome = phone.engine.syncNow()

            assertEquals(PullOutcome.PULLED, outcome)
            assertEquals(listOf(PULLED), phone.server.log)
        }

    @Test
    fun `AC-15 sync now does not pull after sending was stopped by a 401`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.queue.enqueue(Action.MoveByHand("", "task-laundry", MONDAY, WEDNESDAY, null))
            phone.server.thenReply(status(HttpStatusCode.Unauthorized, "unauthorized"))

            val outcome = phone.engine.syncNow()

            assertEquals(PullOutcome.UNAUTHORIZED, outcome)
            assertEquals(listOf(SENT), phone.server.log)
        }

    @Test
    fun `AC-15 sync now pulls the answer of the server to the actions it just sent`() =
        storeTest { harness ->
            val phone = phoneWithMondayPlan(harness.openStore())
            phone.queue.enqueue(Action.EditTask("", renamedLaundry))
            phone.server.thenPull(answerFeed(feed(cursor = 11, tasks = listOf(renamedLaundry))))

            phone.engine.syncNow()

            assertEquals(
                "Tøjvask",
                phone.store
                    .serverCopy()
                    .tasks
                    .single { it.id == "task-laundry" }
                    .title,
            )
            assertEquals(11, phone.store.syncState().cursor)
        }
}
