package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * T-9 the network comes back during a send backoff (spec 003 AC-14 "sends
 * the same actions with the same ids again", AC-15 "when the network comes
 * back"): `onNetworkBack()` ends the backoff wait at once and the actions
 * that failed are sent again right away with the same ids. An action still
 * held for Undo (AC-39) is not sent early by it.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen is virtual time 0;
 * the phone has Monday's plan from 08:00 (cursor 10). Four sends fail in a
 * row (at 0, 2, 6 and 14 seconds), so the next resend would wait 16 seconds,
 * until 30 seconds; the network comes back at 19 seconds.
 */
class SyncEngineNetworkBackTest {
    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    private val renameLaundry = Action.EditTask("", task("task-laundry", title = "Tøjvask"))
    private val dentistLater = Action.PostponeReminder("", "task-dentist", TUESDAY, minutes = 30)

    private val failedSendTimes = listOf(0L, 2_000, 6_000, 14_000)
    private val networkBackAt = 19.seconds

    @Test
    fun `AC-14 network back during a backoff sends the failed actions again at once with the same ids`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = listOf(renameLaundry, dentistLater).map { phone.queue.enqueue(it).clientActionId }
            phone.server.thenReply(connectionLost, connectionLost, connectionLost, connectionLost)
            backgroundScope.launch { phone.engine.sendDue() }
            advanceTimeBy(networkBackAt)
            assertEquals(failedSendTimes, phone.server.batches.map { it.atMillis }, "four failed sends")

            phone.engine.onNetworkBack()
            runCurrent()

            assertEquals(failedSendTimes + networkBackAt.inWholeMilliseconds, phone.server.batches.map { it.atMillis })
            assertEquals(List(5) { made }, phone.server.batches.map { it.ids })
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-15 network back while the app is open sends a change waiting for its resend at once and pulls`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.start(backgroundScope)
            runCurrent()
            phone.server.thenReply(connectionLost, connectionLost, connectionLost, connectionLost)
            val made = phone.engine.enqueue(renameLaundry)
            advanceTimeBy(networkBackAt)
            assertEquals(failedSendTimes, phone.server.batches.map { it.atMillis }, "four failed sends")

            phone.engine.onNetworkBack()
            runCurrent()

            assertEquals(
                networkBackAt.inWholeMilliseconds,
                phone.server.batches
                    .last()
                    .atMillis,
            )
            assertEquals(List(5) { listOf(made.clientActionId) }, phone.server.batches.map { it.ids })
            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(PULLED, phone.server.log.last(), "a pull follows the send")
        }

    @Test
    fun `AC-39 when the network comes back a Done still held for Undo is not sent with the failed actions`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val failed = phone.queue.enqueue(renameLaundry).clientActionId
            phone.server.thenReply(connectionLost, connectionLost, connectionLost, connectionLost)
            backgroundScope.launch { phone.engine.sendDue() }
            advanceTimeBy(networkBackAt - 2.seconds)
            val done = phone.queue.enqueue(Action.MarkDone("", "task-laundry", MONDAY)).clientActionId
            advanceTimeBy(2.seconds)

            phone.engine.onNetworkBack()
            runCurrent()

            assertEquals(
                listOf(failed),
                phone.server.batches
                    .last()
                    .ids,
                "only the failed rename at once",
            )
            assertEquals(false, done in phone.server.sentIds, "the Done is not sent during its hold")
            assertEquals(listOf(done), phone.queuedIds(), "the Done waits for its hold")
        }

    @Test
    fun `AC-14 without the network coming back the failed actions wait out their backoff`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.queue.enqueue(renameLaundry)
            phone.server.thenReply(connectionLost, connectionLost, connectionLost, connectionLost)
            backgroundScope.launch { phone.engine.sendDue() }

            advanceTimeBy(1.minutes)

            assertEquals(failedSendTimes + 30_000L, phone.server.batches.map { it.atMillis })
        }
}
