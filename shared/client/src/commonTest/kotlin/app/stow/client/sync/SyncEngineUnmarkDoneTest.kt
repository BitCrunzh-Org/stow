package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.FeedKind
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * Slice 003 T-42 (AC-39a, with AC-13, AC-14, AC-39): `UnmarkDone` in the queue.
 * It is not held. That every new kind of action is not held and gives a notice
 * when refused is in [ActionQueueTest] and [SyncEngineSendEdgeCaseTest].
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class SyncEngineUnmarkDoneTest {
    private val done = Action.MarkDone("", "task-laundry", MONDAY)
    private val back = Action.UnmarkDone("", "task-laundry", MONDAY)

    @Test
    fun `AC-39a taking back a mark the server has is sent at once`() =
        storeTest { harness ->
            val phone = Phone(harness.openStore(), FakeActionsServer(testScheduler), testScheduler)
            val sent = phone.queue.enqueue(back)

            phone.engine.sendDue()

            assertEquals(listOf(listOf(sent)), phone.server.batches.map { it.actions })
        }

    @Test
    fun `AC-39a when the mark is still unsent both are sent in the order they were made`() =
        storeTest { harness ->
            val phone = Phone(harness.openStore(), FakeActionsServer(testScheduler), testScheduler)
            val made = listOf(phone.queue.enqueue(done), phone.queue.enqueue(back))

            phone.engine.sendDue()
            assertEquals(emptyList(), phone.server.batches, "nothing passes the mark while it is held")
            advanceTimeBy(UNDO_HOLD + 1.seconds)
            phone.engine.sendDue()

            assertEquals(listOf(made), phone.server.batches.map { it.actions })
        }

    @Test
    fun `AC-39a a tick taken back offline is still taken back after the app starts again`() =
        storeTest { harness ->
            val before = occurrence("occ", "task-laundry")
            val now = Now(MONDAY, LocalTime(15, 0))
            val first = harness.openStore()
            val marked = feed(1, tasks = listOf(task("task-laundry")), occurrences = listOf(before))
            first.applyFeed(marked.copy(settings = settings()), FeedKind.SNAPSHOT, FIRST_PULL)
            val phone = Phone(first, FakeActionsServer(testScheduler), testScheduler)
            phone.queue.enqueue(done)
            phone.queue.enqueue(back)

            val reopened = harness.openStore()
            val unsent = reopened.pendingActions().map { it.action }
            val shown = LocalApply.shownPlan(reopened.serverCopy(), unsent, now).occurrences.single()

            assertEquals(listOf("MarkDone", "UnmarkDone"), unsent.map { it::class.simpleName })
            assertEquals(OccurrenceStatus.PLANNED, shown.status)
            assertEquals(MONDAY, shown.date)
        }
}
