package app.stow.client.store

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.EntityKind
import app.stow.api.NextDetailsDto
import app.stow.api.Tombstone
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-36 (spec 003 AC-49, AC-35 "kept on the server"; plan 003 "store/Stow.sq":
 * "view settings come from the server copy"): the phone keeps the view
 * settings the change feed sends in its server copy, like the plan settings.
 *
 * Required API (beyond T-3's store):
 * - `ServerCopy.viewSettings: ViewSettingsDto? = null`, the last field: null
 *   until a feed has carried view settings. The views fall back to the
 *   defaults themselves (T-11).
 * - `ActionKind.UPDATE_VIEW_SETTINGS`, the kind of `Action.UpdateViewSettings`.
 * - `applyFeed`: a snapshot replaces the stored view settings with the feed's
 *   (none when the feed has none); changes keep them when the feed has none
 *   and replace them when it has some.
 */
class LocalStoreViewSettingsTest {
    private val weekFirst =
        ViewSettingsDto(
            startView = AppViewDto.WEEK,
            weekHidden = false,
            todayHidden = true,
            calendarOn = false,
            next = NextDetailsDto().copy(thenLine = true),
            week = WeekDetailsDto().copy(time = true),
        )

    private val onlyNext = ViewSettingsDto(todayHidden = true, weekHidden = true)

    @Test
    fun `AC-49 a new store has no view settings`() =
        storeTest { harness ->
            assertNull(harness.openStore().serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 a snapshot stores the view settings it carries`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot.copy(viewSettings = weekFirst), FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(weekFirst, store.serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 the default view settings are stored as sent`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot.copy(viewSettings = ViewSettingsDto()), FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(ViewSettingsDto(), store.serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 a snapshot replaces the stored view settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(viewSettings = weekFirst), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(mondaySnapshot.copy(cursor = 20, viewSettings = onlyNext), FeedKind.SNAPSHOT, SECOND_PULL)

            assertEquals(onlyNext, store.serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 a snapshot without view settings leaves the copy without view settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(viewSettings = weekFirst), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 20, tasks = listOf(task("task-laundry"))), FeedKind.SNAPSHOT, SECOND_PULL)

            assertNull(store.serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 changes without view settings keep the stored view settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(viewSettings = weekFirst), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 12, tasks = listOf(task("task-shopping")), settings = settings(energyPerDay = 4)),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(weekFirst, store.serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 changes with view settings replace the stored view settings and keep the plan settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(viewSettings = weekFirst), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, viewSettings = onlyNext), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(onlyNext, store.serverCopy().viewSettings)
            assertEquals(mondaySnapshot.settings, store.serverCopy().settings)
        }

    @Test
    fun `AC-49 the first view settings can arrive with changes`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, viewSettings = weekFirst), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(weekFirst, store.serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 tombstones for tasks occurrences and moves keep the view settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(viewSettings = weekFirst), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(
                    cursor = 12,
                    tombstones =
                        listOf(
                            Tombstone(EntityKind.TASK, "task-laundry"),
                            Tombstone(EntityKind.OCCURRENCE, "occ-dentist-wed"),
                            Tombstone(EntityKind.MOVE, "2"),
                        ),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(weekFirst, store.serverCopy().viewSettings)
        }

    @Test
    fun `AC-35 the stored view settings are still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(
                mondaySnapshot.copy(viewSettings = weekFirst),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )
            driver.close()

            assertEquals(weekFirst, harness.openStore().serverCopy().viewSettings)
        }

    @Test
    fun `AC-49 a stored UpdateViewSettings comes back from the queue as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val change = Action.UpdateViewSettings("action-views", weekFirst)

            store.addPending(change, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(change), store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-49 UpdateViewSettings has its own action kind`() {
        assertEquals(ActionKind.UPDATE_VIEW_SETTINGS, Action.UpdateViewSettings("a", ViewSettingsDto()).kind)
    }
}
