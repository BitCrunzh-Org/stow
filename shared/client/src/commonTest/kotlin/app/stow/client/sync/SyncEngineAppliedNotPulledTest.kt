package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-9 a change the server has applied but the phone has not pulled yet
 * (spec 003 AC-16 "the views show the server's plan with only the
 * still-unsent actions applied on top", AC-13 "every change shows in every
 * view at once", AC-12 "closing and reopening the app without network shows
 * the same plan").
 *
 * Between "the server answered Applied" and "a pull brought the change back"
 * the change is in neither the queue nor the server copy. It must not vanish
 * from the shown plan in that gap: not when the pull right after the send
 * fails, not when a local change re-reads the plan while the pull is still
 * on its way, and not across an app restart. Once a successful pull covers
 * it, the plan is the server's version, with nothing shown twice.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; the phone has
 * Monday's plan from 08:00 (laundry "Vasketøj" today, the dentist on
 * Tuesday, cursor 10). The user renames laundry to "Tøjvask".
 */
class SyncEngineAppliedNotPulledTest {
    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    private val renamedLaundry = task("task-laundry", title = "Tøjvask")
    private val renameLaundry = Action.EditTask("", renamedLaundry)
    private val laundryDone = Action.MarkDone("", "task-laundry", MONDAY)

    private fun ShownPlan.title(taskId: String): String? = tasks.firstOrNull { it.id == taskId }?.title

    private fun ShownPlan.laundryToday(): OccurrenceStatus? =
        occurrences.firstOrNull { it.taskId == "task-laundry" && it.repeatDate == MONDAY }?.status

    private fun Phone.shown(): ShownPlan = assertNotNull(engine.plan.value, "the engine has a shown plan")

    @Test
    fun `AC-16 a change the server applied stays in the plan when the pull after the send fails`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            phone.server.thenPull(pullConnectionLost)

            phone.engine.syncNow()

            assertEquals(emptyList(), phone.queuedIds(), "the server applied the rename")
            assertEquals("Tøjvask", phone.shown().title("task-laundry"))
        }

    @Test
    fun `AC-20 listeners are never told a plan without the applied change when the pull after the send fails`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            val listener = RecordingListener()
            phone.listeners.add(listener)
            phone.server.thenPull(pullConnectionLost)

            phone.engine.syncNow()

            val titles = listener.plans.map { it.title("task-laundry") }
            assertTrue(titles.all { it == "Tøjvask" }, "laundry titles told to listeners: $titles")
        }

    @Test
    fun `AC-13 a later local change keeps showing a change the server applied but the phone has not pulled`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            phone.server.thenPull(pullConnectionLost)
            phone.engine.syncNow()

            phone.engine.enqueue(laundryDone)

            val shown = phone.shown()
            assertEquals("Tøjvask", shown.title("task-laundry"), "the applied rename")
            assertEquals(OccurrenceStatus.DONE, shown.laundryToday(), "the new unsent Done")
        }

    @Test
    fun `AC-13 a local change made while the pull after a send is on its way keeps showing the applied change`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            val gate = CompletableDeferred<Unit>()
            phone.server.thenPull(pullAfter(gate, answerFeed(feed(cursor = 11, tasks = listOf(renamedLaundry)))))
            backgroundScope.launch { phone.engine.syncNow() }
            runCurrent()
            assertEquals(emptyList(), phone.queuedIds(), "the rename was sent and applied")
            assertEquals(1, phone.server.pullsInFlight, "the pull is on its way")

            phone.engine.enqueue(laundryDone)

            val during = phone.shown()
            assertEquals("Tøjvask", during.title("task-laundry"), "the applied rename while the pull waits")
            assertEquals(OccurrenceStatus.DONE, during.laundryToday())
            gate.complete(Unit)
            runCurrent()
            val after = phone.shown()
            assertEquals("Tøjvask", after.title("task-laundry"), "the rename as the server has it")
            assertEquals(OccurrenceStatus.DONE, after.laundryToday(), "the unsent Done still on top")
        }

    @Test
    fun `AC-16 after the next successful pull the plan shows the version from the server of an applied change`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            phone.server.thenPull(pullConnectionLost)
            phone.engine.syncNow()
            // Someone renamed it again on the server after the phone's rename.
            val serverVersion = task("task-laundry", title = "Tøjvask og tørretumbler")
            phone.server.thenPull(answerFeed(feed(cursor = 12, tasks = listOf(serverVersion))))

            phone.engine.syncNow()

            assertEquals("Tøjvask og tørretumbler", phone.shown().title("task-laundry"))
        }

    @Test
    fun `AC-16 an added task the server applied shows once and then as the server has it after the next pull`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(Action.AddTask("", task("task-call", title = "Ring til mor")))
            phone.server.thenPull(pullConnectionLost)
            phone.engine.syncNow()
            assertEquals("Ring til mor", phone.shown().title("task-call"), "shown while not pulled yet")
            val serverTask = task("task-call", title = "Ring til mor i aften")
            val serverOccurrence = occurrence("occ-call-mon", "task-call")
            phone.server.thenPull(
                answerFeed(feed(cursor = 11, tasks = listOf(serverTask), occurrences = listOf(serverOccurrence))),
            )

            phone.engine.syncNow()

            val shown = phone.shown()
            assertEquals(listOf("Ring til mor i aften"), shown.tasks.filter { it.id == "task-call" }.map { it.title })
            val callToday = shown.occurrences.filter { it.taskId == "task-call" && it.repeatDate == MONDAY }
            assertEquals(listOf("occ-call-mon"), callToday.map { it.id }, "one occurrence and no duplicate")
        }

    @Test
    fun `AC-12 a change the server applied but the phone has not pulled still shows after an app restart`() =
        storeTest { harness ->
            val store = harness.openStore()
            val phone = phone(store)
            phone.engine.enqueue(renameLaundry)
            phone.server.pullOtherwise = pullConnectionLost
            phone.engine.syncNow()

            val reopened = Phone(store, phone.server, testScheduler)
            reopened.engine.pull()

            assertEquals("Tøjvask", reopened.shown().title("task-laundry"))
        }
}
