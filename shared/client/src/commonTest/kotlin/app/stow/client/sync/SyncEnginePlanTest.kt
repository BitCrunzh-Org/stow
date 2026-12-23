package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.EntityKind
import app.stow.api.RejectReason
import app.stow.api.Tombstone
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-9 the shown plan (plan 003 "sync/SyncEngine.kt"; spec 003 AC-16, with
 * AC-13): the server wins. After every pull and every local change the
 * engine's plan flow holds the server copy with only the still-unsent actions
 * applied on top (through `LocalApply`); an action the server rejected leaves
 * the queue and its effect leaves the plan.
 *
 * Required API (named here; the plan calls it `StateFlow<PlanState>`):
 * - `val plan: StateFlow<ShownPlan?>` — null until the engine has read the
 *   store; then the shown plan for the clock's now in the plan's time zone.
 * - `suspend fun enqueue(action: Action): Action` and
 *   `suspend fun cancel(clientActionId: String): Boolean` — the queue's
 *   enqueue and Undo (T-6) that also update [plan].
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; the phone has
 * Monday's plan from 08:00 (laundry today, the dentist on Tuesday, cursor 10).
 */
class SyncEnginePlanTest {
    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    private val laundryDone = Action.MarkDone("", "task-laundry", MONDAY)
    private val renamedLaundry = task("task-laundry", title = "Tøjvask")
    private val renameLaundry = Action.EditTask("", renamedLaundry)

    private fun ShownPlan.title(taskId: String): String? = tasks.firstOrNull { it.id == taskId }?.title

    private fun ShownPlan.laundryToday(): OccurrenceStatus? =
        occurrences.firstOrNull { it.taskId == "task-laundry" && it.repeatDate == MONDAY }?.status

    private fun Phone.shown(): ShownPlan = assertNotNull(engine.plan.value, "the engine has a shown plan")

    @Test
    fun `AC-16 after a pull the plan shows the changes from the server`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(answerFeed(feed(cursor = 11, tasks = listOf(renamedLaundry))))

            phone.engine.pull()

            assertEquals("Tøjvask", phone.shown().title("task-laundry"))
        }

    @Test
    fun `AC-16 after a pull the plan shows the unsent actions on top of the plan from the server`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(laundryDone)
            phone.server.thenPull(answerFeed(feed(cursor = 11, tasks = listOf(renamedLaundry))))

            phone.engine.pull()

            val shown = phone.shown()
            assertEquals("Tøjvask", shown.title("task-laundry"), "the server's change")
            assertEquals(OccurrenceStatus.DONE, shown.laundryToday(), "the unsent Done on top")
        }

    @Test
    fun `AC-16 after a full replace the plan shows the new full plan with the unsent actions on top`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(laundryDone)
            val fullPlan =
                mondaySnapshot.copy(
                    cursor = 40,
                    tasks = listOf(task("task-laundry", title = "Tøjvask")),
                    occurrences = mondaySnapshot.occurrences.filter { it.taskId == "task-laundry" },
                    moves = emptyList(),
                )
            phone.server.thenPull(invalidCursor, answerFeed(fullPlan))

            phone.engine.pull()

            val shown = phone.shown()
            assertEquals(listOf("task-laundry"), shown.tasks.map { it.id })
            assertEquals("Tøjvask", shown.title("task-laundry"))
            assertEquals(OccurrenceStatus.DONE, shown.laundryToday())
        }

    @Test
    fun `AC-16 a delete from the server wins over an unsent Done`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(laundryDone)
            phone.server.thenPull(
                answerFeed(
                    feed(
                        cursor = 11,
                        tombstones =
                            listOf(
                                Tombstone(EntityKind.TASK, "task-laundry"),
                                Tombstone(EntityKind.OCCURRENCE, "occ-laundry-mon"),
                            ),
                    ),
                ),
            )

            phone.engine.pull()

            val shown = phone.shown()
            assertNull(shown.title("task-laundry"))
            assertNull(shown.laundryToday())
        }

    @Test
    fun `AC-16 a local change shows in the plan at once without network`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.pullOtherwise = pullConnectionLost

            phone.engine.enqueue(renameLaundry)

            assertEquals("Tøjvask", phone.shown().title("task-laundry"))
        }

    @Test
    fun `AC-16 Undo takes the change out of the plan at once`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.engine.enqueue(laundryDone)

            val cancelled = phone.engine.cancel(made.clientActionId)

            assertEquals(true, cancelled)
            assertEquals(OccurrenceStatus.PLANNED, phone.shown().laundryToday())
        }

    @Test
    fun `AC-16 a rejected change leaves the queue and its effect leaves the plan`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.engine.enqueue(renameLaundry)
            phone.server.otherwise = rejecting(mapOf(made.clientActionId to RejectReason.NOT_APPLICABLE))

            phone.engine.syncNow()

            assertEquals(emptyList(), phone.queuedIds())
            assertEquals("Vasketøj", phone.shown().title("task-laundry"))
            assertEquals(1, phone.store.notices().size)
        }

    @Test
    fun `AC-16 an applied change stays in the plan once the server has it`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            phone.server.thenPull(answerFeed(feed(cursor = 11, tasks = listOf(renamedLaundry))))

            phone.engine.syncNow()

            assertEquals(emptyList(), phone.queuedIds())
            assertEquals("Tøjvask", phone.shown().title("task-laundry"))
        }

    @Test
    fun `AC-16 a failed pull keeps showing the stored plan with the unsent actions`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.engine.enqueue(laundryDone)
            phone.server.thenPull(pullConnectionLost)

            phone.engine.pull()

            val shown = phone.shown()
            assertEquals("Vasketøj", shown.title("task-laundry"))
            assertEquals(OccurrenceStatus.DONE, shown.laundryToday())
        }

    @Test
    fun `AC-16 load gives a fresh engine the stored plan without telling the listeners`() =
        storeTest { harness ->
            val store = harness.openStore()
            phone(store)
            val fresh = Phone(store, FakeActionsServer(testScheduler), testScheduler)
            val listener = RecordingListener()
            fresh.listeners.add(listener)
            assertNull(fresh.engine.plan.value)

            fresh.engine.load()

            assertEquals("Vasketøj", fresh.shown().title("task-laundry"))
            assertEquals(emptyList(), listener.plans)
        }
}
