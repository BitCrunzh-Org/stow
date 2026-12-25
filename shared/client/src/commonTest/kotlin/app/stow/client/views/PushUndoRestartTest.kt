package app.stow.client.views

import app.cash.sqldelight.db.SqlDriver
import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.client.store.FeedKind
import app.stow.client.store.SqlDelightStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.move
import app.stow.client.store.StoreHarness
import app.stow.client.store.storeTest
import app.stow.client.sync.FakeActionsServer
import app.stow.client.sync.Phone
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.answerFeed
import app.stow.domain.Now
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-21b the push's Undo survives an app restart (spec 003 AC-29; #26 answer 6: a push can be undone for the
 * rest of the same day; answer 7: that day has passed means a date before today, after midnight). Each test
 * confirms a push on one phone, closes its store (the app is closed) and opens a new store, engine and flow on
 * the same database (the app is opened again), against the fake server.
 *
 * Required API (names chosen here), in `views/PushFlow.kt` (see also `LocalStoreKeptPushTest`):
 * - `interface PushUndoKeeper { suspend fun kept(): KeptPush?; suspend fun keep(push: KeptPush);
 *    suspend fun forget() }`, with `class MemoryPushUndo : PushUndoKeeper` (the default, as today) and
 *   `class StoredPushUndo(store: LocalStore) : PushUndoKeeper` over `keptPush`, `keepPush` and `forgetPush`.
 * - `class PushFlow(port: PushFlowPort, timeout: Duration = PUSH_PREVIEW_TIMEOUT,
 *    keeper: PushUndoKeeper = MemoryPushUndo())`: `confirm` keeps the push in [PushUndoKeeper] (replacing an
 *   older one); `undo` and `canUndo` read it from there, so a new flow over the same store still offers it.
 * - `suspend fun canUndo(today: LocalDate): Boolean` (now suspending): a kept push of an earlier day is
 *   forgotten. `undo` on a later day says TooLate and forgets it; Undo used (TakenOut or Sent) forgets it.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; Monday's plan with plan settings (laundry today,
 * moves 1 and 2, cursor 10). When the push reaches the server it moves laundry to Tuesday (move 3).
 */
class PushUndoRestartTest {
    private val now = Now(MONDAY, LocalTime(10, 0))
    private val pushMoves = listOf(move(3, reason = MoveReasonDto.Push, actor = ActorDto.USER))
    private val afterPush = feed(cursor = 11, moves = pushMoves)

    /** One start of the app: its driver (closed when the app closes), phone and push flow over the stored Undo. */
    private class AppStart(
        val driver: SqlDriver,
        val phone: Phone,
    ) {
        val store get() = phone.store
        val flow = PushFlow(SyncPushPort(phone.engine, phone.api), keeper = StoredPushUndo(phone.store))

        /** The plan the app shows from its store, without asking the server. */
        suspend fun shownFromStore(): ShownPlan {
            phone.engine.load()
            return assertNotNull(phone.engine.plan.value)
        }

        fun close() = driver.close()
    }

    private fun TestScope.start(
        harness: StoreHarness,
        server: FakeActionsServer,
    ): AppStart {
        val driver = harness.openDriver()
        return AppStart(driver, Phone(SqlDelightStore(driver), server, testScheduler))
    }

    /** The first start: Monday's plan stored, and the push confirmed on it (not sent yet). */
    private suspend fun TestScope.pushedThenClosed(
        harness: StoreHarness,
        server: FakeActionsServer,
    ): String {
        val app = start(harness, server)
        app.store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        val pushed = app.flow.confirm(app.shownFromStore(), now)
        app.close()
        return pushed.clientActionId
    }

    @Test
    fun `AC-29 after a restart the same day Undo is still offered`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            pushedThenClosed(harness, server)

            val app = start(harness, server)

            assertTrue(app.flow.canUndo(MONDAY))
        }

    @Test
    fun `AC-29 after a restart Undo of a push not sent yet takes it out of the queue`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            val pushedId = pushedThenClosed(harness, server)
            val app = start(harness, server)

            val outcome = app.flow.undo(app.shownFromStore(), MONDAY)
            app.phone.engine.syncNow()

            assertEquals(PushUndo.TakenOut, outcome)
            assertTrue(pushedId !in server.sentIds)
            assertEquals(emptyList(), app.phone.queuedIds())
        }

    @Test
    fun `AC-29 after a restart Undo of a sent push queues UndoMoves with that push's move ids`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            server.pullOtherwise = answerFeed(afterPush)
            val first = start(harness, server)
            first.store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            val pushed = first.flow.confirm(first.shownFromStore(), now)
            first.phone.engine.syncNow()
            first.close()
            val app = start(harness, server)

            val undone = assertIs<PushUndo.Sent>(app.flow.undo(app.shownFromStore(), MONDAY))

            assertTrue(pushed.clientActionId in server.sentIds)
            assertEquals(listOf(3L), undone.action.moveIds)
            assertEquals(listOf(undone.action.clientActionId), app.phone.queuedIds())
        }

    @Test
    fun `AC-29 once Undo is used after a restart it is no longer offered also after the next restart`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            pushedThenClosed(harness, server)
            val second = start(harness, server)
            second.flow.undo(second.shownFromStore(), MONDAY)
            second.close()

            val app = start(harness, server)

            assertFalse(app.flow.canUndo(MONDAY))
            assertEquals(PushUndo.NothingToUndo, app.flow.undo(app.shownFromStore(), MONDAY))
            assertNull(app.store.keptPush())
        }

    @Test
    fun `AC-29 after midnight a restarted app offers no Undo and forgets the push`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            pushedThenClosed(harness, server)

            val app = start(harness, server)

            assertFalse(app.flow.canUndo(TUESDAY))
            assertNull(app.store.keptPush())
        }

    @Test
    fun `AC-29 an Undo tapped after midnight in a restarted app is too late and leaves the push alone`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            val pushedId = pushedThenClosed(harness, server)
            val app = start(harness, server)

            val outcome = app.flow.undo(app.shownFromStore(), TUESDAY)

            assertEquals(PushUndo.TooLate, outcome)
            assertEquals(listOf(pushedId), app.phone.queuedIds())
            assertNull(app.store.keptPush())
        }

    @Test
    fun `AC-29 only the latest push is undone after a restart`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            val firstId = pushedThenClosed(harness, server)
            val second = start(harness, server)
            val secondId = second.flow.confirm(second.shownFromStore(), now).clientActionId
            second.close()
            val app = start(harness, server)

            assertEquals(PushUndo.TakenOut, app.flow.undo(app.shownFromStore(), MONDAY))

            assertEquals(listOf(firstId), app.phone.queuedIds())
            assertTrue(secondId !in app.phone.queuedIds())
            assertFalse(app.flow.canUndo(MONDAY))
        }

    @Test
    fun `AC-29 AC-9 after sign-out a restarted app offers no Undo`() =
        storeTest { harness ->
            val server = FakeActionsServer(testScheduler)
            pushedThenClosed(harness, server)
            val second = start(harness, server)
            second.store.wipe()
            second.close()

            val app = start(harness, server)

            assertFalse(app.flow.canUndo(MONDAY))
        }
}
