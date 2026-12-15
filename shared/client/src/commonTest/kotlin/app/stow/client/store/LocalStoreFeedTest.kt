package app.stow.client.store

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.EntityKind
import app.stow.api.MoveTargetDto
import app.stow.api.RejectReason
import app.stow.api.Tombstone
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.fullOccurrence
import app.stow.client.store.StoreFixtures.fullTask
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.move
import app.stow.client.store.StoreFixtures.movesOfEveryKind
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.StoreFixtures.tasksWithEveryRepeatRule
import app.stow.domain.OccurrenceStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * T-3 local store: the server copy and the feed cursor (AC-12), stored from
 * `GET /api/changes` in one transaction (AC-15). A snapshot (no cursor, or
 * after `invalid_cursor`) replaces the copy; changes upsert and delete.
 */
class LocalStoreFeedTest {
    @Test
    fun `AC-12 a new store has no plan and no cursor`() =
        storeTest { harness ->
            val store = harness.openStore()

            assertCopyEquals(feed(cursor = 0), store.serverCopy())
            assertNull(store.syncState().cursor)
            assertNull(store.syncState().lastPullAt)
            assertNull(store.syncState().accountEmail)
        }

    @Test
    fun `AC-15 a snapshot stores the full plan with its cursor and pull time`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            assertCopyEquals(mondaySnapshot, store.serverCopy())
            assertEquals(10, store.syncState().cursor)
            assertEquals(FIRST_PULL, store.syncState().lastPullAt)
        }

    @Test
    fun `AC-12 the copy keeps every field of tasks occurrences moves and settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            val everything =
                feed(
                    cursor = 7,
                    tasks = tasksWithEveryRepeatRule + fullTask,
                    occurrences = listOf(fullOccurrence),
                    moves = movesOfEveryKind,
                    settings = settings(),
                )

            store.applyFeed(everything, FeedKind.SNAPSHOT, FIRST_PULL)

            assertCopyEquals(everything, store.serverCopy())
        }

    @Test
    fun `AC-15 a snapshot replaces the whole earlier copy`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            val fullPlanAgain =
                feed(
                    cursor = 25,
                    tasks = listOf(task("task-shopping", title = "Indkøb")),
                    occurrences = listOf(occurrence("occ-shopping", "task-shopping")),
                    moves = listOf(move(9, taskId = "task-shopping")),
                    settings = settings(energyPerDay = 5),
                )

            store.applyFeed(fullPlanAgain, FeedKind.SNAPSHOT, SECOND_PULL)

            assertCopyEquals(fullPlanAgain, store.serverCopy())
            assertEquals(25, store.syncState().cursor)
            assertEquals(SECOND_PULL, store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 a snapshot without plan settings leaves the copy without plan settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 11, tasks = listOf(task("task-laundry"))), FeedKind.SNAPSHOT, SECOND_PULL)

            assertNull(store.serverCopy().settings)
        }

    @Test
    fun `AC-16 a snapshot keeps unsent actions notices snoozes and the account`() =
        storeTest { harness ->
            val store = harness.openStore()
            val done = Action.MarkDone("action-1", "task-laundry", MONDAY)
            store.setAccountEmail("mia@example.org")
            store.addPending(done, notBefore = FIRST_PULL)
            store.addNotice(RejectReason.ANCHORED, ActionKind.EDIT_TASK, "task-dentist", "Tandlæge")
            store.snooze("task-laundry", MONDAY, until = SECOND_PULL)

            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(listOf(done), store.pendingActions().map { it.action })
            assertEquals(listOf("task-dentist"), store.notices().map { it.taskId })
            assertEquals(listOf("task-laundry"), store.snoozes().map { it.taskId })
            assertEquals("mia@example.org", store.syncState().accountEmail)
        }

    @Test
    fun `AC-15 changes add new tasks occurrences and moves and keep the rest`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            val shopping = task("task-shopping", title = "Indkøb")
            val shoppingMonday = occurrence("occ-shopping", "task-shopping")
            val shoppingMove = move(3, taskId = "task-shopping")

            store.applyFeed(
                feed(
                    cursor = 12,
                    tasks = listOf(shopping),
                    occurrences = listOf(shoppingMonday),
                    moves = listOf(shoppingMove),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            val expected =
                mondaySnapshot.copy(
                    tasks = mondaySnapshot.tasks + shopping,
                    occurrences = mondaySnapshot.occurrences + shoppingMonday,
                    moves = mondaySnapshot.moves + shoppingMove,
                )
            assertCopyEquals(expected, store.serverCopy())
        }

    @Test
    fun `AC-15 changes replace the task occurrence and move with the same id`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            val renamed = task("task-laundry", title = "Vasketøj og tørretumbler")
            val laundryDone = occurrence("occ-laundry-mon", "task-laundry", status = OccurrenceStatus.DONE)
            val movedOnAgain = move(1, to = MoveTargetDto.Slot(WEDNESDAY, null))

            store.applyFeed(
                feed(
                    cursor = 12,
                    tasks = listOf(renamed),
                    occurrences = listOf(laundryDone),
                    moves = listOf(movedOnAgain),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            val copy = store.serverCopy()
            assertEquals(listOf(renamed), copy.tasks.filter { it.id == "task-laundry" })
            assertEquals(listOf(laundryDone), copy.occurrences.filter { it.id == "occ-laundry-mon" })
            assertEquals(listOf(movedOnAgain), copy.moves.filter { it.id == 1L })
            assertEquals(mondaySnapshot.tasks.size, copy.tasks.size)
            assertEquals(mondaySnapshot.occurrences.size, copy.occurrences.size)
            assertEquals(mondaySnapshot.moves.size, copy.moves.size)
        }

    @Test
    fun `AC-15 changes without settings keep the stored plan settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, tasks = listOf(task("task-shopping"))), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(mondaySnapshot.settings, store.serverCopy().settings)
        }

    @Test
    fun `AC-15 changes with settings replace the stored plan settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            val lowerLimits = settings(energyPerDay = 4)

            store.applyFeed(feed(cursor = 12, settings = lowerLimits), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(lowerLimits, store.serverCopy().settings)
        }

    @Test
    fun `AC-15 tombstones delete the named task occurrence move and settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(
                    cursor = 12,
                    tombstones =
                        listOf(
                            Tombstone(EntityKind.TASK, "task-laundry"),
                            Tombstone(EntityKind.OCCURRENCE, "occ-dentist-wed"),
                            Tombstone(EntityKind.MOVE, "2"),
                            Tombstone(EntityKind.SETTINGS, "settings"),
                        ),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            val copy = store.serverCopy()
            assertEquals(listOf("task-dentist"), copy.tasks.map { it.id })
            assertEquals(false, copy.occurrences.any { it.id == "occ-dentist-wed" })
            assertEquals(true, copy.occurrences.any { it.id == "occ-dentist-tue" })
            assertEquals(listOf(1L), copy.moves.map { it.id })
            assertNull(copy.settings)
        }

    @Test
    fun `AC-15 a tombstone for something not stored changes nothing`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(
                    cursor = 12,
                    tombstones =
                        listOf(
                            Tombstone(EntityKind.TASK, "task-unknown"),
                            Tombstone(EntityKind.OCCURRENCE, "occ-unknown"),
                            Tombstone(EntityKind.MOVE, "999"),
                        ),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertCopyEquals(mondaySnapshot, store.serverCopy())
            assertEquals(12, store.syncState().cursor)
        }

    @Test
    fun `AC-15 changes advance the cursor and the last pull time`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(12, store.syncState().cursor)
            assertEquals(SECOND_PULL, store.syncState().lastPullAt)
            assertCopyEquals(mondaySnapshot, store.serverCopy())
        }

    @Test
    fun `AC-15 a snapshot that fails half-way leaves the earlier copy and cursor`() =
        storeTest { harness ->
            val driver = FailingDriver(harness.openDriver())
            val store = SqlDelightStore(driver)
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            driver.failFromWrite = 3
            assertFailsWith<InjectedFailure> {
                store.applyFeed(bigFeed(cursor = 30), FeedKind.SNAPSHOT, SECOND_PULL)
            }
            driver.failFromWrite = null

            assertCopyEquals(mondaySnapshot, store.serverCopy())
            assertEquals(10, store.syncState().cursor)
            assertEquals(FIRST_PULL, store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 changes that fail half-way leave the earlier copy and cursor`() =
        storeTest { harness ->
            val driver = FailingDriver(harness.openDriver())
            val store = SqlDelightStore(driver)
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            driver.failFromWrite = 3
            assertFailsWith<InjectedFailure> {
                store.applyFeed(bigFeed(cursor = 30), FeedKind.CHANGES, SECOND_PULL)
            }
            driver.failFromWrite = null

            assertCopyEquals(mondaySnapshot, store.serverCopy())
            assertEquals(10, store.syncState().cursor)
            assertEquals(FIRST_PULL, store.syncState().lastPullAt)
        }

    @Test
    fun `AC-15 the store takes the next feed after a failed one`() =
        storeTest { harness ->
            val driver = FailingDriver(harness.openDriver())
            val store = SqlDelightStore(driver)
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            driver.failFromWrite = 3
            assertFailsWith<InjectedFailure> {
                store.applyFeed(bigFeed(cursor = 30), FeedKind.CHANGES, SECOND_PULL)
            }
            driver.failFromWrite = null

            store.applyFeed(bigFeed(cursor = 30), FeedKind.SNAPSHOT, SECOND_PULL)

            assertCopyEquals(bigFeed(cursor = 30), store.serverCopy())
            assertEquals(30, store.syncState().cursor)
        }

    /** A feed with many rows, so a failure on the third write is half-way through it. */
    private fun bigFeed(cursor: Long) =
        feed(
            cursor = cursor,
            tasks = (1..4).map { task("task-big-$it", title = "Opgave $it") },
            occurrences = (1..4).map { occurrence("occ-big-$it", "task-big-$it") },
            moves = (201L..204L).map { move(it, taskId = "task-big-1") },
            settings = settings(energyPerDay = 6),
            tombstones = listOf(Tombstone(EntityKind.TASK, "task-laundry")),
            viewSettings = ViewSettingsDto(startView = AppViewDto.WEEK),
        )
}
