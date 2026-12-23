package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.SubtaskFixtures.FILL
import app.stow.client.store.SubtaskFixtures.HANG
import app.stow.client.store.SubtaskFixtures.SORT
import app.stow.client.store.SubtaskFixtures.laundry
import app.stow.client.store.SubtaskFixtures.laundryOn
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Spec 006 T-3 "Phone store and sync" (AC-9, AC-5, AC-4): ticking sends
 * `MarkSubtask` at once (it is not held for Undo like Done), is queued and
 * shown at once while offline, and a second tap unticks; the subtasks and
 * marks a pull brings are what the plan shows.
 *
 * API used: `SyncEngine.enqueue`, `sendDue`, `pull`, `plan` (slice 003);
 * `ShownPlan.subtasks(taskId)` and `ShownPlan.subtasksDone(taskId, repeatDate)`
 * (named in `LocalApplySubtasksTest`).
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; the phone has
 * daily laundry with three steps (sort, fill, hang), sort ticked today.
 */
class SyncEngineSubtasksTest {
    private val plan =
        feed(
            cursor = 10,
            tasks = listOf(laundry),
            occurrences = listOf(laundryOn(MONDAY, SORT), laundryOn(TUESDAY)),
            settings = settings(),
        )

    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    private fun tick(subtaskId: String) = Action.MarkSubtask("", "task-laundry", MONDAY, subtaskId, done = true)

    private fun untick(subtaskId: String) = Action.MarkSubtask("", "task-laundry", MONDAY, subtaskId, done = false)

    private fun Phone.shown(): ShownPlan = assertNotNull(engine.plan.value, "the engine has a shown plan")

    private fun Phone.marksToday(): Set<String> = shown().subtasksDone("task-laundry", MONDAY)

    @Test
    fun `AC-9 a tick is sent at once and not held for Undo`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.engine.enqueue(tick(FILL.id))

            phone.engine.sendDue()

            assertEquals(listOf(listOf(made.clientActionId)), phone.server.batches.map { it.ids })
            assertEquals(
                0L,
                phone.server.batches
                    .single()
                    .atMillis,
                "sent without waiting",
            )
        }

    @Test
    fun `AC-9 a tick shows at once without network`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.otherwise = connectionLost
            phone.server.pullOtherwise = pullConnectionLost

            phone.engine.enqueue(tick(FILL.id))

            assertEquals(setOf(SORT.id, FILL.id), phone.marksToday())
        }

    @Test
    fun `AC-9 a tick made offline stays queued and shown after the send fails`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.otherwise = connectionLost
            val made = phone.engine.enqueue(tick(HANG.id))

            backgroundScope.launch { phone.engine.sendDue() }
            runCurrent()

            assertEquals(listOf(made.clientActionId), phone.queuedIds())
            assertEquals(setOf(SORT.id, HANG.id), phone.marksToday())
        }

    @Test
    fun `AC-9 a second tap made offline unticks at once and both taps are queued in order`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.otherwise = connectionLost
            phone.server.pullOtherwise = pullConnectionLost

            val first = phone.engine.enqueue(tick(FILL.id))
            val second = phone.engine.enqueue(untick(FILL.id))

            assertEquals(setOf(SORT.id), phone.marksToday())
            assertEquals(listOf(first.clientActionId, second.clientActionId), phone.queuedIds())
        }

    @Test
    fun `AC-9 the queued tick keeps its occurrence subtask and state`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())

            val made = phone.engine.enqueue(tick(FILL.id))

            assertEquals(tick(FILL.id).copy(clientActionId = made.clientActionId), made)
            assertEquals(listOf<Action>(made), phone.store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-5 after a pull the plan shows the subtasks and marks from the server`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val edited = laundry.copy(subtasks = listOf(FILL, HANG))
            phone.server.thenPull(
                answerFeed(feed(cursor = 11, tasks = listOf(edited), occurrences = listOf(laundryOn(MONDAY, HANG)))),
            )

            phone.engine.pull()

            assertEquals(listOf(FILL, HANG), phone.shown().subtasks("task-laundry"))
            assertEquals(setOf(HANG.id), phone.marksToday())
        }

    @Test
    fun `AC-4 a tick that arrives through a pull for one day leaves the next repeat unticked`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val allTicked = laundryOn(MONDAY, SORT, FILL, HANG)
            phone.server.thenPull(answerFeed(feed(cursor = 11, occurrences = listOf(allTicked))))

            phone.engine.pull()

            assertEquals(setOf(SORT.id, FILL.id, HANG.id), phone.marksToday())
            assertEquals(emptySet(), phone.shown().subtasksDone("task-laundry", TUESDAY))
        }

    @Test
    fun `AC-9 an unsent tick stays shown on top of a pull that does not have it yet`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.otherwise = connectionLost
            phone.engine.enqueue(tick(HANG.id))
            phone.server.thenPull(answerFeed(feed(cursor = 11, tasks = listOf(laundry.copy(title = "Tøjvask")))))

            phone.engine.pull()

            assertEquals(
                "Tøjvask",
                phone
                    .shown()
                    .tasks
                    .single()
                    .title,
            )
            assertEquals(setOf(SORT.id, HANG.id), phone.marksToday())
        }
}
