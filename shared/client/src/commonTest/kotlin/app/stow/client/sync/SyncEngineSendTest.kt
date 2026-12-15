package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.SqlDelightStore
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * T-8 sync, the sending half (plan 003 "sync/SyncEngine.kt"; spec 003 AC-14,
 * AC-16 notice part). Pulling, triggers and `SyncStatus` are T-9.
 *
 * Required API (from the plan, named here for T-8):
 * - `SyncEngine(store: LocalStore, queue: ActionQueue, api: StowApi, clock: kotlin.time.Clock)`
 *   (more parameters with defaults may follow in T-9).
 * - `suspend fun sendDue(): SendOutcome` — sends every due action, in queue
 *   order, at most 500 per `POST /api/actions`. After a network error, a
 *   timeout or a 5xx it records the failed try in the store
 *   (`recordAttempt`, next try = now + backoff), waits for the backoff
 *   (2 s, doubling, at most 5 minutes; `delay`, so virtual time in tests) and
 *   sends the same actions with the same ids again. A 413 splits the batch
 *   and sends the halves at once. Applied and rejected actions leave the
 *   queue; each rejected one becomes one notice (`LocalStore.addNotice`) with
 *   its `RejectReason`, its `ActionKind`, the task id (null for an action
 *   without a task) and the task title (from the server copy, or from the
 *   action for a task added on the phone). Returns when nothing is due any
 *   more, or at once on a 401. Edge cases (413 on one action, other 4xx,
 *   missing results, taskless rejections, rejected edits) follow the OQ-14
 *   defaults in issue #91; see `SyncEngineSendEdgeCaseTest`.
 * - `enum class SendOutcome { NOTHING_DUE, UNAUTHORIZED }`.
 * - The engine and `ActionQueue.cancel` (Undo) never run at the same time
 *   (review note on PR 88: cancel reads, then deletes), but Undo does not
 *   wait for a send that is waiting for the server.
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class SyncEngineSendTest {
    private val placeholder = ""

    private fun edit(
        id: String,
        title: String = "Vasketøj",
    ) = Action.EditTask(placeholder, task(id, title = title))

    private val laundryDone = Action.MarkDone(placeholder, "task-laundry", MONDAY)
    private val dentistLater = Action.PostponeReminder(placeholder, "task-dentist", TUESDAY, minutes = 30)

    private fun TestScope.phone(store: LocalStore): Phone {
        val server = FakeActionsServer(testScheduler)
        return Phone(store, server, testScheduler)
    }

    /** Enqueues [actions] one after the other (none held) and returns their ids. */
    private suspend fun Phone.make(actions: List<Action>): List<String> {
        val made = actions.map { queue.enqueue(it) }
        return made.map { it.clientActionId }
    }

    private suspend fun LocalStore.noticeParts() = notices().map { Triple(it.reason, it.taskId, it.taskTitle) }

    // AC-14: order and batches

    @Test
    fun `AC-14 sends the due actions in one request in the order they were made`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater, edit("task-gym", "Træning")))

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(listOf(made), phone.server.batches.map { it.ids })
            assertEquals(emptyList(), phone.server.otherRequests, "sending must not call any other route")
        }

    @Test
    fun `AC-14 removes applied actions from the queue and adds no notice`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.make(listOf(edit("task-laundry"), dentistLater))

            phone.engine.sendDue()

            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    @Test
    fun `AC-14 sends no request when the queue is empty`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(emptyList(), phone.server.batches)
        }

    @Test
    fun `AC-14 sends at most 500 actions per request and keeps the order across requests`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make((1..501).map { edit("task-$it") })

            phone.engine.sendDue()

            assertEquals(listOf(500, 1), phone.server.batches.map { it.actions.size })
            assertEquals(made, phone.server.sentIds)
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-14 does not send a Done held for Undo nor anything made after it until the hold has passed`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val first = phone.queue.enqueue(edit("task-gym", "Træning")).clientActionId
            val done = phone.queue.enqueue(laundryDone).clientActionId
            val later = phone.queue.enqueue(dentistLater).clientActionId

            phone.engine.sendDue()

            assertEquals(listOf(first), phone.server.sentIds)
            assertEquals(listOf(done, later), phone.queuedIds())

            advanceTimeBy(UNDO_HOLD + 1.seconds)
            phone.engine.sendDue()

            assertEquals(listOf(first, done, later), phone.server.sentIds)
            assertEquals(emptyList(), phone.queuedIds())
        }

    // AC-14: resend the same ids after a network error, a timeout or a 5xx

    @Test
    fun `AC-14 sends the same actions with the same ids again after a network error`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.thenReply(connectionLost)

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(listOf(made, made), phone.server.batches.map { it.ids })
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-14 sends the same actions with the same ids again after a 5xx`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.thenReply(
                status(HttpStatusCode.ServiceUnavailable),
                status(HttpStatusCode.InternalServerError),
            )

            phone.engine.sendDue()

            assertEquals(listOf(made, made, made), phone.server.batches.map { it.ids })
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-14 sends the same actions with the same ids again after the server does not answer in time`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.thenReply(neverAnswers)

            phone.engine.sendDue()

            assertEquals(listOf(made, made), phone.server.batches.map { it.ids })
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-14 adds no notice and drops nothing when a send fails`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.otherwise = connectionLost

            backgroundScope.launch { phone.engine.sendDue() }
            runCurrent()

            assertEquals(1, phone.server.batches.size)
            assertEquals(made, phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    @Test
    fun `AC-14 stores the failed try and the next try 2 seconds later with each action`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.otherwise = connectionLost

            backgroundScope.launch { phone.engine.sendDue() }
            runCurrent()

            val failedAt =
                SYNC_START +
                    phone.server.batches
                        .single()
                        .atMillis.milliseconds
            phone.store.pendingActions().forEach { pending ->
                assertEquals(1, pending.attempts, "attempts of ${pending.action.clientActionId}")
                assertEquals(failedAt + 2.seconds, pending.notBefore, "next try of ${pending.action.clientActionId}")
            }
        }

    @Test
    fun `AC-14 waits 2 seconds before the first resend and twice as long before each next one up to 5 minutes`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.make(listOf(edit("task-laundry")))
            phone.server.otherwise = connectionLost

            backgroundScope.launch { phone.engine.sendDue() }
            // 2 + 4 + ... + 256 s = 510 s, then three resends 5 minutes apart.
            advanceTimeBy(510.seconds + 5.minutes * 3 + 1.seconds)

            val waits =
                phone.server.batches
                    .map { it.atMillis }
                    .zipWithNext { a, b -> (b - a) / 1000 }
            assertEquals(listOf(2L, 4, 8, 16, 32, 64, 128, 256, 300, 300, 300), waits)
        }

    @Test
    fun `AC-14 waits 2 seconds again after a send has gone through`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.make(listOf(edit("task-laundry")))
            phone.server.thenReply(connectionLost, connectionLost)
            phone.engine.sendDue()
            assertEquals(listOf(0L, 2_000, 6_000), phone.server.batches.map { it.atMillis })

            phone.make(listOf(dentistLater))
            phone.server.thenReply(connectionLost)
            phone.engine.sendDue()

            val lastTwo =
                phone.server.batches
                    .takeLast(2)
                    .map { it.atMillis }
            assertEquals(2_000L, lastTwo[1] - lastTwo[0])
        }

    @Test
    fun `AC-14 after an app restart sends the same ids that failed before`() =
        storeTest { harness ->
            val firstDriver = harness.openDriver()
            val before = phone(SqlDelightStore(firstDriver))
            val made = before.make(listOf(edit("task-laundry"), dentistLater))
            before.server.otherwise = connectionLost
            val sending = backgroundScope.launch { before.engine.sendDue() }
            runCurrent()
            assertEquals(listOf(made), before.server.batches.map { it.ids })
            sending.cancel()
            before.api.close()
            firstDriver.close()

            advanceTimeBy(1.minutes)
            val after = phone(harness.openStore())
            after.engine.sendDue()

            assertEquals(listOf(made), after.server.batches.map { it.ids })
            assertEquals(emptyList(), after.queuedIds())
        }

    // AC-14: 413 and 401

    @Test
    fun `AC-14 splits a batch the server finds too large and sends every action once in order`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make((1..5).map { edit("task-$it") })
            phone.server.otherwise = tooLargeAbove(2)

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            val accepted = phone.server.batches.filter { it.actions.size <= 2 }
            assertEquals(made, accepted.flatMap { it.ids })
            assertTrue(
                phone.server.batches
                    .first()
                    .actions.size == 5,
                "the first try sends the whole batch",
            )
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-14 sends the halves of a too large batch at once without waiting`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.make((1..4).map { edit("task-$it") })
            phone.server.otherwise = tooLargeAbove(2)

            phone.engine.sendDue()

            assertEquals(
                listOf(0L),
                phone.server.batches
                    .map { it.atMillis }
                    .distinct(),
            )
        }

    @Test
    fun `AC-14 stops sending on 401 and keeps the actions in the queue`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.otherwise = status(HttpStatusCode.Unauthorized, "unauthorized")

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.UNAUTHORIZED, outcome)
            assertEquals(1, phone.server.batches.size, "no resend after a 401")
            assertEquals(made, phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    @Test
    fun `AC-14 sends no later batch after a 401`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.make((1..4).map { edit("task-$it") })
            // The first half of the split batch is refused with 401.
            phone.server.thenReply(status(HttpStatusCode.PayloadTooLarge, "too_large"))
            phone.server.otherwise = status(HttpStatusCode.Unauthorized, "unauthorized")

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.UNAUTHORIZED, outcome)
            assertEquals(listOf(4, 2), phone.server.batches.map { it.actions.size })
            assertEquals(4, phone.queuedIds().size)
        }

    // AC-16: rejections become notices

    @Test
    fun `AC-16 a rejected action leaves the queue and the others in its batch are applied`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-gym", "Træning"), edit("task-laundry"), dentistLater))
            phone.server.otherwise = rejecting(mapOf(made[1] to RejectReason.TASK_NOT_FOUND))

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(listOf(made), phone.server.batches.map { it.ids }, "a rejection is not sent again")
            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(1, phone.store.notices().size)
        }

    @Test
    fun `AC-16 a rejected action becomes one notice with its reason naming the task`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val copy = feed(cursor = 1, tasks = listOf(task("task-laundry", title = "Vasketøj")))
            phone.store.applyFeed(copy, FeedKind.SNAPSHOT, SYNC_START)
            val done = phone.queue.enqueue(laundryDone).clientActionId
            advanceTimeBy(UNDO_HOLD)
            phone.server.otherwise = rejecting(mapOf(done to RejectReason.TOO_LATE))

            phone.engine.sendDue()

            assertEquals(listOf(Triple(RejectReason.TOO_LATE, "task-laundry", "Vasketøj")), phone.store.noticeParts())
        }

    @Test
    fun `AC-16 every RejectReason becomes a notice with that reason in the order of the actions`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val reasons = RejectReason.entries
            val titles = reasons.map { "Opgave ${it.ordinal + 1}" }
            val tasks = reasons.indices.map { task("task-$it", title = titles[it]) }
            phone.store.applyFeed(feed(cursor = 1, tasks = tasks), FeedKind.SNAPSHOT, SYNC_START)
            val made = phone.make(tasks.map { Action.Unanchor(placeholder, it.id) })
            phone.server.otherwise = rejecting(made.zip(reasons).toMap())

            phone.engine.sendDue()

            val expected = reasons.indices.map { Triple(reasons[it], "task-$it", titles[it]) }
            assertEquals(expected, phone.store.noticeParts())
        }

    @Test
    fun `AC-16 a rejected new task is named by the title it was added with`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val added = phone.make(listOf(Action.AddTask(placeholder, task("task-new", title = "Ring til tandlægen"))))
            phone.server.otherwise = rejecting(mapOf(added.single() to RejectReason.NOT_APPLICABLE))

            phone.engine.sendDue()

            assertEquals(
                listOf(Triple(RejectReason.NOT_APPLICABLE, "task-new", "Ring til tandlægen")),
                phone.store.noticeParts(),
            )
        }

    // AC-14 with Undo (review note on PR 88): never send an action Undo is taking back

    @Test
    fun `AC-14 does not send a Done while Undo is taking it back`() =
        storeTest { harness ->
            val store = GatedDeleteStore(harness.openStore())
            val phone = phone(store)
            val done = phone.queue.enqueue(laundryDone).clientActionId

            // Undo just before the hold ends: it has read the queue and is about to delete the Done.
            advanceTimeBy(UNDO_HOLD - 1.seconds)
            val gate = store.holdNextDelete()
            val undo = async { phone.queue.cancel(done) }
            runCurrent()

            // The hold has passed when the engine runs, but the Done is still stored.
            advanceTimeBy(2.seconds)
            val send = async { phone.engine.sendDue() }
            runCurrent()

            gate.complete(Unit)
            advanceUntilIdle()

            assertTrue(undo.await(), "Undo started within the hold")
            assertEquals(SendOutcome.NOTHING_DUE, send.await())
            assertEquals(emptyList(), phone.server.sentIds, "the server must not get an action the user took back")
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-14 Undo of a held Done does not wait for a send that is waiting for the server`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val first = phone.make(listOf(edit("task-gym", "Træning")))
            val serverAnswers = CompletableDeferred<Unit>()
            phone.server.thenReply(applyAllAfter(serverAnswers))
            val send = async { phone.engine.sendDue() }
            runCurrent()
            assertEquals(1, phone.server.batches.size, "the send is waiting for the server")

            val undo =
                async {
                    val done = phone.queue.enqueue(laundryDone)
                    phone.queue.cancel(done.clientActionId)
                }
            runCurrent()

            assertTrue(undo.isCompleted, "Undo must answer at once, not after the server")
            assertTrue(undo.await())
            serverAnswers.complete(Unit)
            advanceUntilIdle()
            assertEquals(SendOutcome.NOTHING_DUE, send.await())
            assertEquals(first, phone.server.sentIds)
            assertEquals(emptyList(), phone.queuedIds())
        }
}
