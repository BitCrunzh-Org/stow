package app.stow.client.store

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.stow.api.Action
import app.stow.api.EntityKind
import app.stow.api.OccurrenceDto
import app.stow.api.StowJson
import app.stow.api.SubtaskDto
import app.stow.api.TaskDto
import app.stow.api.Tombstone
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.SubtaskFixtures.FILL
import app.stow.client.store.SubtaskFixtures.HANG
import app.stow.client.store.SubtaskFixtures.SORT
import app.stow.client.store.SubtaskFixtures.laundry
import app.stow.client.store.SubtaskFixtures.laundryOn
import app.stow.client.store.SubtaskFixtures.shopping
import app.stow.client.store.SubtaskFixtures.shoppingMonday
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 006 T-3 "Phone store and sync" (AC-5, AC-4, AC-12; plan 006
 * "shared/client"): the phone keeps each task's subtask list and each
 * occurrence's done marks as the change feed sends them, from the full plan
 * and from changes, also across a restart. They live in two tables of
 * `Stow.sq` with the server's shape (V11 `subtasks` and `subtask_done`),
 * without the account, which the phone has only one of:
 * - `subtask (task_id TEXT, id TEXT, title TEXT, position INTEGER)`,
 *   position 0 first;
 * - `subtask_done (task_id TEXT, repeat_date TEXT, subtask_id TEXT)`, the
 *   repeat date as ISO text like `local_snooze`.
 * `serverCopy()` gives them back in `TaskDto.subtasks` (in order) and
 * `OccurrenceDto.subtasksDone`. A mark goes with its subtask, as on the
 * server: a task change that drops a subtask drops its marks. Rows stored
 * before the field existed read as no subtasks and no marks. `Stow.sq` is
 * changed in place (no `.sqm` migration; the trial app starts from a new
 * store).
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class LocalStoreSubtasksTest {
    private val plan =
        feed(
            cursor = 10,
            tasks = listOf(laundry, shopping),
            occurrences =
                listOf(
                    laundryOn(MONDAY, SORT, FILL),
                    laundryOn(TUESDAY),
                    shoppingMonday,
                ),
            settings = settings(),
        )

    private suspend fun LocalStore.storedTask(id: String): TaskDto = serverCopy().tasks.single { it.id == id }

    private suspend fun LocalStore.marksOf(occurrenceId: String): Set<String> =
        serverCopy()
            .occurrences
            .single { it.id == occurrenceId }
            .subtasksDone
            .toSet()

    /** The rows of the `subtask` table as (task, id, title, position), by task and position. */
    private fun SqlDriver.subtaskRows(): List<List<String>> =
        rows("SELECT task_id, id, title, position FROM subtask ORDER BY task_id, position", 4)

    /** The rows of the `subtask_done` table as (task, repeat date, subtask), sorted. */
    private fun SqlDriver.doneRows(): List<List<String>> =
        rows("SELECT task_id, repeat_date, subtask_id FROM subtask_done ORDER BY task_id, repeat_date, subtask_id", 3)

    private fun SqlDriver.rows(
        sql: String,
        columns: Int,
    ): List<List<String>> =
        executeQuery(
            identifier = null,
            sql = sql,
            mapper = { cursor ->
                val rows = mutableListOf<List<String>>()
                while (cursor.next().value) {
                    rows += (0 until columns).map { cursor.getString(it).orEmpty() }
                }
                QueryResult.Value(rows)
            },
            parameters = 0,
        ).value

    private fun row(
        taskId: String,
        subtask: SubtaskDto,
        position: Int,
    ): List<String> = listOf(taskId, subtask.id, subtask.title, position.toString())

    private fun mark(
        taskId: String,
        repeatDate: String,
        subtask: SubtaskDto,
    ): List<String> = listOf(taskId, repeatDate, subtask.id)

    // Full plan

    @Test
    fun `AC-5 a snapshot stores each subtask of a task in order in the subtask table`() =
        storeTest { harness ->
            val driver = harness.openDriver()

            SqlDelightStore(driver).applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(
                listOf(row("task-laundry", SORT, 0), row("task-laundry", FILL, 1), row("task-laundry", HANG, 2)),
                driver.subtaskRows(),
            )
        }

    @Test
    fun `AC-5 a snapshot stores the done marks of each occurrence in the subtask_done table`() =
        storeTest { harness ->
            val driver = harness.openDriver()

            SqlDelightStore(driver).applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(
                listOf(mark("task-laundry", "2026-12-14", FILL), mark("task-laundry", "2026-12-14", SORT)),
                driver.doneRows(),
            )
        }

    @Test
    fun `AC-5 the copy gives back the subtask list in order with the task`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(listOf(SORT, FILL, HANG), store.storedTask("task-laundry").subtasks)
            assertEquals(emptyList(), store.storedTask("task-shopping").subtasks)
        }

    @Test
    fun `AC-4 the copy gives back the done marks per occurrence`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(setOf(SORT.id, FILL.id), store.marksOf("occ-laundry-2026-12-14"))
            assertEquals(emptySet(), store.marksOf("occ-laundry-2026-12-15"), "Tuesday's repeat starts unticked")
            assertEquals(emptySet(), store.marksOf("occ-shopping-mon"))
        }

    @Test
    fun `AC-4 a moved occurrence keeps its marks in the store`() =
        storeTest { harness ->
            val store = harness.openStore()
            val movedToTuesday = laundryOn(MONDAY, SORT).copy(date = TUESDAY)

            store.applyFeed(plan.copy(occurrences = listOf(movedToTuesday)), FeedKind.SNAPSHOT, FIRST_PULL)

            val stored = store.serverCopy().occurrences.single()
            assertEquals(TUESDAY, stored.date)
            assertEquals(MONDAY, stored.repeatDate)
            assertEquals(listOf(SORT.id), stored.subtasksDone)
        }

    @Test
    fun `AC-5 a snapshot replaces the subtasks and marks stored before`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(mondaySnapshot.copy(cursor = 20), FeedKind.SNAPSHOT, SECOND_PULL)

            assertEquals(emptyList(), driver.subtaskRows())
            assertEquals(emptyList(), driver.doneRows())
        }

    // Changes

    @Test
    fun `AC-5 changes replace the subtask list of a changed task`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val dry = SubtaskDto("sub-dry", "Tørretumbler")
            val edited = laundry.copy(subtasks = listOf(FILL, SORT.copy(title = "Sortér"), dry))

            store.applyFeed(feed(cursor = 11, tasks = listOf(edited)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(listOf(FILL, SORT.copy(title = "Sortér"), dry), store.storedTask("task-laundry").subtasks)
            assertEquals(
                listOf(
                    row("task-laundry", FILL, 0),
                    row("task-laundry", SORT.copy(title = "Sortér"), 1),
                    row("task-laundry", dry, 2),
                ),
                driver.subtaskRows(),
            )
        }

    @Test
    fun `AC-5 changes that rename a subtask keep its marks`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val renamed = laundry.copy(subtasks = listOf(SORT.copy(title = "Sortér"), FILL, HANG))

            store.applyFeed(feed(cursor = 11, tasks = listOf(renamed)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(setOf(SORT.id, FILL.id), store.marksOf("occ-laundry-2026-12-14"))
        }

    @Test
    fun `AC-5 changes that drop a subtask drop its marks`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val withoutSort = laundry.copy(subtasks = listOf(FILL, HANG))

            store.applyFeed(feed(cursor = 11, tasks = listOf(withoutSort)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(setOf(FILL.id), store.marksOf("occ-laundry-2026-12-14"))
            assertEquals(listOf(mark("task-laundry", "2026-12-14", FILL)), driver.doneRows())
        }

    @Test
    fun `AC-5 changes to an occurrence replace its marks`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 11, occurrences = listOf(laundryOn(MONDAY, HANG), laundryOn(TUESDAY, SORT))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(setOf(HANG.id), store.marksOf("occ-laundry-2026-12-14"))
            assertEquals(setOf(SORT.id), store.marksOf("occ-laundry-2026-12-15"))
            assertEquals(
                listOf(
                    mark("task-laundry", "2026-12-14", HANG),
                    mark("task-laundry", "2026-12-15", SORT),
                ),
                driver.doneRows(),
            )
        }

    @Test
    fun `AC-5 changes that untick every subtask of an occurrence leave it with no marks`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 11, occurrences = listOf(laundryOn(MONDAY))), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(emptySet(), store.marksOf("occ-laundry-2026-12-14"))
            assertEquals(emptyList(), driver.doneRows())
        }

    @Test
    fun `AC-5 changes that carry only the task keep the marks of its occurrences`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            val changes = feed(cursor = 11, tasks = listOf(laundry.copy(title = "Tøjvask")))
            store.applyFeed(changes, FeedKind.CHANGES, SECOND_PULL)

            assertEquals(setOf(SORT.id, FILL.id), store.marksOf("occ-laundry-2026-12-14"))
            assertEquals(listOf(SORT, FILL, HANG), store.storedTask("task-laundry").subtasks)
        }

    @Test
    fun `AC-5 changes that carry only an occurrence keep the subtask list of its task`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            val changes = feed(cursor = 11, occurrences = listOf(laundryOn(MONDAY, HANG)))
            store.applyFeed(changes, FeedKind.CHANGES, SECOND_PULL)

            assertEquals(listOf(SORT, FILL, HANG), store.storedTask("task-laundry").subtasks)
        }

    @Test
    fun `AC-5 changes can give a task without subtasks its first subtasks`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val list = SubtaskDto("sub-list", "Skriv liste")

            store.applyFeed(
                feed(cursor = 11, tasks = listOf(shopping.copy(subtasks = listOf(list)))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(listOf(list), store.storedTask("task-shopping").subtasks)
            assertEquals(emptySet(), store.marksOf("occ-shopping-mon"))
        }

    @Test
    fun `AC-5 changes that remove every subtask leave the task with none and no marks`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            val changes = feed(cursor = 11, tasks = listOf(laundry.copy(subtasks = emptyList())))
            store.applyFeed(changes, FeedKind.CHANGES, SECOND_PULL)

            assertEquals(emptyList(), store.storedTask("task-laundry").subtasks)
            assertEquals(emptySet(), store.marksOf("occ-laundry-2026-12-14"))
            assertEquals(emptyList(), driver.subtaskRows())
            assertEquals(emptyList(), driver.doneRows())
        }

    @Test
    fun `AC-5 a task tombstone deletes its subtasks and their marks`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(
                    cursor = 11,
                    tombstones =
                        listOf(
                            Tombstone(EntityKind.TASK, "task-laundry"),
                            Tombstone(EntityKind.OCCURRENCE, "occ-laundry-2026-12-14"),
                            Tombstone(EntityKind.OCCURRENCE, "occ-laundry-2026-12-15"),
                        ),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(emptyList(), driver.subtaskRows())
            assertEquals(emptyList(), driver.doneRows())
        }

    @Test
    fun `AC-5 a task that comes back after a tombstone has only the subtasks the feed carries`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            store.applyFeed(
                feed(cursor = 11, tombstones = listOf(Tombstone(EntityKind.TASK, "task-laundry"))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            store.applyFeed(
                feed(cursor = 12, tasks = listOf(laundry.copy(subtasks = listOf(HANG)))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(listOf(HANG), store.storedTask("task-laundry").subtasks)
        }

    // Occurrence tombstones (review follow-up): the marks are keyed by task and repeat date, so an occurrence
    // tombstone deletes the marks of the stored occurrence it names, unless the same feed brings an occurrence
    // with that task and repeat date again (then the marks are the ones that occurrence carries).

    @Test
    fun `AC-5 an occurrence tombstone deletes the marks of that occurrence`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 11, tombstones = listOf(Tombstone(EntityKind.OCCURRENCE, "occ-laundry-2026-12-14"))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(emptyList(), driver.doneRows())
            assertEquals(listOf(SORT, FILL, HANG), store.storedTask("task-laundry").subtasks)
        }

    @Test
    fun `AC-4 an occurrence tombstone keeps the marks of the task's other occurrences`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            val tuesdayTicked = plan.copy(occurrences = listOf(laundryOn(MONDAY, SORT), laundryOn(TUESDAY, HANG)))
            store.applyFeed(tuesdayTicked, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 11, tombstones = listOf(Tombstone(EntityKind.OCCURRENCE, "occ-laundry-2026-12-14"))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(listOf(mark("task-laundry", "2026-12-15", HANG)), driver.doneRows())
            assertEquals(setOf(HANG.id), store.marksOf("occ-laundry-2026-12-15"))
        }

    @Test
    fun `AC-5 an occurrence tombstone keeps the marks a new occurrence with the same task and repeat date brings`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val again = laundryOn(MONDAY, HANG).copy(id = "occ-laundry-mon-again")

            store.applyFeed(
                feed(
                    cursor = 11,
                    occurrences = listOf(again),
                    tombstones = listOf(Tombstone(EntityKind.OCCURRENCE, "occ-laundry-2026-12-14")),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(listOf(mark("task-laundry", "2026-12-14", HANG)), driver.doneRows())
            assertEquals(setOf(HANG.id), store.marksOf("occ-laundry-mon-again"))
        }

    @Test
    fun `AC-5 a tombstone for an occurrence the phone does not have leaves every mark`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 11, tombstones = listOf(Tombstone(EntityKind.OCCURRENCE, "occ-unknown"))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(
                listOf(mark("task-laundry", "2026-12-14", FILL), mark("task-laundry", "2026-12-14", SORT)),
                driver.doneRows(),
            )
        }

    // Restart, old rows, sign-out

    @Test
    fun `AC-5 the subtasks and marks are still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            driver.close()

            val copy = harness.openStore().serverCopy()

            assertEquals(laundry, copy.tasks.single { it.id == "task-laundry" })
            assertEquals(
                setOf(SORT.id, FILL.id),
                copy.occurrences
                    .single { it.id == "occ-laundry-2026-12-14" }
                    .subtasksDone
                    .toSet(),
            )
        }

    @Test
    fun `AC-5 a task stored before the field existed reads as no subtasks`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val full = StowJson.encodeToJsonElement(TaskDto.serializer(), shopping).jsonObject
            driver.execute(null, "INSERT OR REPLACE INTO task (id, json) VALUES (?, ?)", 2) {
                bindString(0, shopping.id)
                bindString(1, JsonObject(full - "subtasks").toString())
            }
            driver.close()

            val read = harness.openStore().storedTask("task-shopping")

            assertEquals(emptyList(), read.subtasks)
            assertEquals(shopping, read)
        }

    @Test
    fun `AC-5 an occurrence stored before the field existed reads as no marks`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val full = StowJson.encodeToJsonElement(OccurrenceDto.serializer(), shoppingMonday).jsonObject
            driver.execute(null, "INSERT OR REPLACE INTO occurrence (id, json) VALUES (?, ?)", 2) {
                bindString(0, shoppingMonday.id)
                bindString(1, JsonObject(full - "subtasksDone").toString())
            }
            driver.close()

            val read =
                harness
                    .openStore()
                    .serverCopy()
                    .occurrences
                    .single()

            assertEquals(emptyList(), read.subtasksDone)
            assertEquals(shoppingMonday, read)
        }

    @Test
    fun `AC-5 signing out deletes every subtask and mark`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            store.wipe()

            assertEquals(emptyList(), driver.subtaskRows())
            assertEquals(emptyList(), driver.doneRows())
        }

    @Test
    fun `AC-5 a failed feed leaves the subtasks and marks as they were`() =
        storeTest { harness ->
            val driver = FailingDriver(harness.openDriver())
            val store = SqlDelightStore(driver)
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val before = store.serverCopy()
            driver.failFromWrite = 2

            runCatching {
                store.applyFeed(
                    feed(
                        cursor = 11,
                        tasks = listOf(laundry.copy(subtasks = listOf(HANG))),
                        occurrences = listOf(laundryOn(MONDAY, HANG)),
                    ),
                    FeedKind.CHANGES,
                    SECOND_PULL,
                )
            }
            driver.failFromWrite = null

            assertEquals(before.tasks.toSet(), store.serverCopy().tasks.toSet())
            assertEquals(before.occurrences.toSet(), store.serverCopy().occurrences.toSet())
        }

    // The queue

    @Test
    fun `AC-9 a queued MarkSubtask comes back from the queue as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val tick = Action.MarkSubtask("action-tick", "task-laundry", MONDAY, HANG.id, done = true)
            val untick = Action.MarkSubtask("action-untick", "task-laundry", MONDAY, HANG.id, done = false)

            store.addPending(tick, notBefore = FIRST_PULL)
            store.addPending(untick, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(tick, untick), store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-2 a queued EditTask with a subtask list comes back from the queue as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val edit = Action.EditTask("action-edit", laundry.copy(subtasks = listOf(HANG, SORT)))

            store.addPending(edit, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(edit), store.pendingActions().map { it.action })
        }

    // The progress switch (AC-12)

    @Test
    fun `AC-12 the progress switch turned off is stored and read back`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val off = ViewSettingsDto(subtaskProgress = false)
            SqlDelightStore(driver).applyFeed(plan.copy(viewSettings = off), FeedKind.SNAPSHOT, FIRST_PULL)
            driver.close()

            assertEquals(
                false,
                harness
                    .openStore()
                    .serverCopy()
                    .viewSettings
                    ?.subtaskProgress,
            )
        }

    @Test
    fun `AC-12 view settings stored before the progress switch existed read it as on`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val full = StowJson.encodeToJsonElement(ViewSettingsDto.serializer(), ViewSettingsDto(calendarOn = false))
            driver.execute(null, "INSERT OR REPLACE INTO view_settings (id, json) VALUES (1, ?)", 1) {
                bindString(0, JsonObject(full.jsonObject - "subtaskProgress").toString())
            }
            driver.close()

            val read = harness.openStore().serverCopy().viewSettings

            assertEquals(ViewSettingsDto(calendarOn = false), read)
            assertTrue(read?.subtaskProgress == true)
        }
}
