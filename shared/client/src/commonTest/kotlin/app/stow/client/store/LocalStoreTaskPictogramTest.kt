package app.stow.client.store

import app.stow.api.Action
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.task
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-38 (spec 003 AC-52; tasks T-38 "client store and sync"): the phone's copy
 * keeps a task's pictogram as the change feed sends it, from the full plan
 * and from changes, also across a restart. A task stored by an app without
 * the field reads as having no pictogram, and a queued `AddTask` or
 * `EditTask` keeps the pictogram it was made with.
 *
 * API used: `TaskDto.pictogram` (`String?`, default null, T-38); the store of
 * slice 003. Store tests run on the JVM target only (see `storeTest`).
 */
class LocalStoreTaskPictogramTest {
    /** Brush teeth, open on Monday, with the Mulberry pictogram `brush_teeth`. */
    private val teeth = task("task-teeth", title = "Børste tænder").copy(pictogram = "brush_teeth")

    private val plan =
        feed(
            cursor = 10,
            tasks = listOf(teeth, task("task-laundry")),
            occurrences =
                listOf(
                    occurrence("occ-teeth-mon", "task-teeth"),
                    occurrence("occ-laundry-mon", "task-laundry"),
                ),
            settings = StoreFixtures.settings(),
        )

    private suspend fun LocalStore.storedTask(id: String): TaskDto = serverCopy().tasks.single { it.id == id }

    @Test
    fun `AC-52 a snapshot keeps the pictogram of a task`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals("brush_teeth", store.storedTask("task-teeth").pictogram)
            assertNull(store.storedTask("task-laundry").pictogram)
        }

    @Test
    fun `AC-52 a task without a pictogram is stored with none`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.serverCopy().tasks.forEach { assertNull(it.pictogram, it.id) }
        }

    @Test
    fun `AC-52 changes set change and clear the pictogram of stored tasks`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val cleared = teeth.copy(pictogram = null)
            val laundry = task("task-laundry").copy(pictogram = "washing_machine")

            store.applyFeed(feed(cursor = 11, tasks = listOf(cleared, laundry)), FeedKind.CHANGES, SECOND_PULL)

            assertNull(store.storedTask("task-teeth").pictogram)
            assertEquals("washing_machine", store.storedTask("task-laundry").pictogram)
        }

    @Test
    fun `AC-52 the pictogram is still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            driver.close()

            val copy = harness.openStore().serverCopy()

            assertEquals(teeth, copy.tasks.single { it.id == "task-teeth" })
        }

    @Test
    fun `AC-52 a task stored before the field existed reads as no pictogram`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val laundry = task("task-laundry")
            val full = StowJson.encodeToJsonElement(TaskDto.serializer(), laundry).jsonObject
            val older = JsonObject(full - "pictogram").toString()
            driver.execute(null, "INSERT OR REPLACE INTO task (id, json) VALUES (?, ?)", 2) {
                bindString(0, laundry.id)
                bindString(1, older)
            }
            driver.close()

            val read = harness.openStore().storedTask("task-laundry")

            assertNull(read.pictogram)
            assertEquals(laundry, read)
        }

    @Test
    fun `AC-52 an AddTask with a pictogram comes back from the queue as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val add = Action.AddTask("action-add", teeth.copy(id = "task-new", date = MONDAY))

            store.addPending(add, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(add), store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-52 an EditTask that clears the pictogram comes back from the queue as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val edit = Action.EditTask("action-edit", teeth.copy(pictogram = null))

            store.addPending(edit, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(edit), store.pendingActions().map { it.action })
        }
}
