package app.stow.client.views

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.api.PushPreviewResponse
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.move
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.client.sync.FakeActionsServer
import app.stow.client.sync.PREVIEWED
import app.stow.client.sync.Phone
import app.stow.client.sync.SENT
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.answerFeed
import app.stow.client.sync.answerPreview
import app.stow.client.sync.applyAllAfter
import app.stow.client.sync.connectionLost
import app.stow.client.sync.pullStatus
import app.stow.domain.Now
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-21 the push flow's real I/O (spec 003 AC-28, AC-29), left open in T-15:
 * [PushFlow] over the sync engine, the queue and the API, against the fake
 * server and an in-memory store.
 *
 * Required API (names chosen here), in `views/SyncPushPort.kt`:
 * - `class SyncPushPort(engine: SyncEngine, api: StowApi) : PushFlowPort`:
 *   `sendQueue()` is `engine.sendDue()` (false on a 401); `fetchPreview()`
 *   is `api.pushPreview()`; `enqueue` is `engine.enqueue`; `takeBack` is
 *   `engine.takeBack` (see [app.stow.client.sync.ActionQueueTakeBackTest]);
 *   `syncNow()` is `engine.syncNow()` and returns the engine's plan after a
 *   stored pull, null when the pull failed.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; Monday's plan with
 * plan settings (laundry today, the Anchored dentist on Tuesday and
 * Wednesday, moves 1 and 2, cursor 10).
 */
class SyncPushPortTest {
    private val now = Now(MONDAY, LocalTime(10, 0))
    private val rename = Action.EditTask("", task("task-laundry", title = "Tøjvask"))

    /** The server's moves for the push: laundry to Tuesday. */
    private val pushMoves = listOf(move(3, reason = MoveReasonDto.Push, actor = ActorDto.USER))
    private val afterPush = feed(cursor = 11, moves = pushMoves)

    private val serverPreview =
        PushPreviewResponse(
            moves = pushMoves,
            occurrences = listOf(occurrence("occ-laundry-mon", "task-laundry")),
            staying = emptyList(),
        )

    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    private fun Phone.flow(): PushFlow = PushFlow(SyncPushPort(engine, api))

    private suspend fun Phone.shown(): ShownPlan {
        engine.syncNow()
        return assertNotNull(engine.plan.value)
    }

    @Test
    fun `AC-28 online the queue is sent before the server's preview is asked for and shown`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.pushPreview = answerPreview(serverPreview)
            phone.engine.enqueue(rename)
            val plan = assertNotNull(phone.engine.plan.value)

            val screen = phone.flow().preview(plan, now)

            assertEquals(PreviewSource.SERVER, screen.source)
            assertEquals(1, screen.text.movingCount)
            assertEquals(listOf(SENT, PREVIEWED), phone.server.log)
        }

    @Test
    fun `AC-28 offline the push screen shows the phone's own preview after 3 seconds`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.otherwise = connectionLost
            phone.server.pushPreview = answerPreview(serverPreview)
            phone.engine.enqueue(rename)
            val plan = assertNotNull(phone.engine.plan.value)

            val screen = phone.flow().preview(plan, now)

            assertEquals(PreviewSource.LOCAL, screen.source)
            assertEquals(3000L, currentTime)
        }

    @Test
    fun `AC-29 Undo before the push was sent takes it out of the queue and the server never sees it`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val flow = phone.flow()
            val plan = phone.shown()
            val pushed = flow.confirm(plan, now)

            assertEquals(PushUndo.TakenOut, flow.undo(assertNotNull(phone.engine.plan.value), MONDAY))
            phone.engine.syncNow()

            assertEquals(emptyList(), phone.queuedIds())
            assertTrue(pushed.clientActionId !in phone.server.sentIds)
        }

    @Test
    fun `AC-29 Undo after the push was sent queues UndoMoves with the ids of that push's moves`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val flow = phone.flow()
            val planAtConfirm = phone.shown()
            phone.server.pullOtherwise = answerFeed(afterPush)
            flow.confirm(planAtConfirm, now)
            phone.engine.syncNow()

            val undone = assertIs<PushUndo.Sent>(flow.undo(planAtConfirm, MONDAY))

            assertEquals(listOf(3L), undone.action.moveIds)
            assertEquals(listOf(undone.action.clientActionId), phone.queuedIds())
        }

    @Test
    fun `AC-29 a push already on its way to the server is not taken out of the queue`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val flow = phone.flow()
            val plan = phone.shown()
            val gate = CompletableDeferred<Unit>()
            phone.server.thenReply(applyAllAfter(gate))
            phone.server.pullOtherwise = answerFeed(afterPush)
            val pushed = flow.confirm(plan, now)

            val sync = async { phone.engine.syncNow() }
            runCurrent()
            val undo = async { flow.undo(plan, MONDAY) }
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            sync.await()

            assertIs<PushUndo.Sent>(undo.await())
            assertEquals(1, phone.server.sentIds.count { it == pushed.clientActionId })
        }

    @Test
    fun `AC-29 when the sync after a sent push fails Undo says try again and stays`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val flow = phone.flow()
            val plan = phone.shown()
            phone.server.pullOtherwise = pullStatus(HttpStatusCode.ServiceUnavailable)
            flow.confirm(plan, now)
            phone.engine.syncNow()

            assertEquals(PushUndo.TryAgain, flow.undo(plan, MONDAY))
            assertTrue(flow.canUndo(MONDAY))
        }
}
