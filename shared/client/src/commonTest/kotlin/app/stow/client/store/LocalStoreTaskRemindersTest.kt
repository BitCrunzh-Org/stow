package app.stow.client.store

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.toDomain
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.fullTask
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.RemindBefore
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 004 T-4 (spec 004 AC-1, AC-2): the phone's copy keeps a task's
 * reminder fields as the change feed sends them, from the full plan and from
 * changes, also across a restart: "remind before" on a fixed-time task, the
 * own reminder time on a task open for the day, and the own reminder changed
 * for one time (`OccurrenceOverridesDto.ownReminder`). The stored rows read
 * back into domain tasks and occurrences with the same values.
 *
 * API used: `TaskDto.remindBefore`, `TaskDto.ownReminder` and
 * `OccurrenceOverridesDto.ownReminder` (T-1); the store of slice 003.
 * Store tests run on the JVM target only (see `storeTest`).
 */
class LocalStoreTaskRemindersTest {
    /** The dentist at 08:30 on Tuesday, reminded 30 minutes before. */
    private val dentist = fullTask.copy(remindBefore = RemindBefore.MIN_30)

    /** Laundry open on Monday, with its own reminder at 17:00. */
    private val laundry = task("task-laundry").copy(ownReminder = LocalTime(17, 0))

    private val laundryAtSix =
        occurrence("occ-laundry-mon", "task-laundry").copy(
            overrides = OccurrenceOverridesDto(ownReminder = LocalTime(18, 0)),
        )

    private val plan =
        feed(
            cursor = 10,
            tasks = listOf(dentist, laundry),
            occurrences = listOf(laundryAtSix, occurrence("occ-dentist-tue", "task-dentist", date = TUESDAY)),
            settings = StoreFixtures.settings(),
        )

    @Test
    fun `AC-1 a snapshot keeps the remind before of a fixed-time task`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(
                RemindBefore.MIN_30,
                store
                    .serverCopy()
                    .tasks
                    .single { it.id == "task-dentist" }
                    .remindBefore,
            )
        }

    @Test
    fun `AC-1 a snapshot keeps the own reminder of a task open for the day`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(
                LocalTime(17, 0),
                store
                    .serverCopy()
                    .tasks
                    .single { it.id == "task-laundry" }
                    .ownReminder,
            )
        }

    @Test
    fun `AC-1 a task without reminder fields is stored with the defaults`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            val stored = store.serverCopy().tasks.single { it.id == "task-laundry" }
            assertEquals(RemindBefore.AT_TIME, stored.remindBefore)
            assertNull(stored.ownReminder)
        }

    @Test
    fun `AC-2 a snapshot keeps the own reminder changed for one time`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            val stored = store.serverCopy().occurrences.single { it.id == "occ-laundry-mon" }
            assertEquals(LocalTime(18, 0), stored.overrides?.ownReminder)
        }

    @Test
    fun `AC-1 changes replace the reminder fields of a stored task`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val earlier = dentist.copy(remindBefore = RemindBefore.MIN_60)
            val noOwnReminder = laundry.copy(ownReminder = null)

            store.applyFeed(feed(cursor = 11, tasks = listOf(earlier, noOwnReminder)), FeedKind.CHANGES, SECOND_PULL)

            val tasks = store.serverCopy().tasks.associateBy { it.id }
            assertEquals(RemindBefore.MIN_60, tasks.getValue("task-dentist").remindBefore)
            assertNull(tasks.getValue("task-laundry").ownReminder)
        }

    @Test
    fun `AC-2 changes that clear the own reminder for one time clear it in the copy`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            val cleared = laundryAtSix.copy(overrides = null)

            store.applyFeed(feed(cursor = 11, occurrences = listOf(cleared)), FeedKind.CHANGES, SECOND_PULL)

            assertNull(
                store
                    .serverCopy()
                    .occurrences
                    .single { it.id == "occ-laundry-mon" }
                    .overrides,
            )
        }

    @Test
    fun `AC-1 the reminder fields are still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            driver.close()

            val copy = harness.openStore().serverCopy()

            assertEquals(setOf(dentist, laundry), copy.tasks.toSet())
            assertEquals(laundryAtSix, copy.occurrences.single { it.id == "occ-laundry-mon" })
        }

    @Test
    fun `AC-1 stored tasks read back as domain tasks with their reminder fields`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            val tasks = store.serverCopy().tasks.associate { it.id to it.toDomain() }

            assertEquals(RemindBefore.MIN_30, tasks.getValue("task-dentist").remindBefore)
            assertEquals(LocalTime(17, 0), tasks.getValue("task-laundry").ownReminder)
        }

    @Test
    fun `AC-2 a stored occurrence reads back as a domain occurrence with its own reminder for one time`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)

            val stored =
                store
                    .serverCopy()
                    .occurrences
                    .single { it.id == "occ-laundry-mon" }
                    .toDomain()

            assertEquals(LocalTime(18, 0), stored.overrides?.ownReminder)
        }

    @Test
    fun `AC-1 an AddTask with reminder fields comes back from the queue as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val add = Action.AddTask("action-add", laundry.copy(id = "task-new", date = MONDAY))

            store.addPending(add, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(add), store.pendingActions().map { it.action })
        }
}
