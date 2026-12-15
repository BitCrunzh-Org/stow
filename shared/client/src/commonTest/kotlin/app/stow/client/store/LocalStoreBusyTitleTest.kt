package app.stow.client.store

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.settings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * T-37 (spec 003 AC-50; plan 003 "Busy time title and Private"): the phone
 * keeps each busy block's title and Private switch, both in the server copy
 * the change feed fills and in an unsent `UpdatePlanSettings`, so the
 * calendar and settings can show the title (and "Optaget" without one).
 *
 * Required API: `BusyBlockDto.title: String? = null` and
 * `BusyBlockDto.private: Boolean = false` (see `shared/api`
 * `BusyBlockTitleTest`); nothing new in the store.
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class LocalStoreBusyTitleTest {
    private val therapy =
        BusyBlockDto(
            days = listOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            start = LocalTime(14, 0),
            end = LocalTime(15, 0),
            energy = 2,
            restAfterMinutes = 30,
            pauses = emptyList(),
            title = "Terapi – æøå 🧠",
            private = true,
        )

    private val titled: PlanSettingsDto =
        settings().let { base ->
            base.copy(busy = base.busy.map { it.copy(title = "Skole") } + therapy)
        }

    @Test
    fun `AC-50 a snapshot keeps the busy titles and Private switches it carries`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot.copy(settings = titled), FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(titled, store.serverCopy().settings)
        }

    @Test
    fun `AC-50 changed plan settings replace the stored busy titles`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(settings = titled), FeedKind.SNAPSHOT, FIRST_PULL)
            val renamed = titled.copy(busy = titled.busy.map { it.copy(title = null, private = false) })

            store.applyFeed(feed(cursor = 20, settings = renamed), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(renamed, store.serverCopy().settings)
        }

    @Test
    fun `AC-50 busy titles survive closing and opening the store`() =
        storeTest { harness ->
            harness.openStore().applyFeed(mondaySnapshot.copy(settings = titled), FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(titled, harness.openStore().serverCopy().settings)
        }

    @Test
    fun `AC-50 an unsent UpdatePlanSettings keeps its busy titles and Private switches`() =
        storeTest { harness ->
            val store = harness.openStore()
            val action = Action.UpdatePlanSettings("a1", titled)

            store.addPending(action, FIRST_PULL)

            val stored = assertIs<Action.UpdatePlanSettings>(store.pendingActions().single().action)
            assertEquals(titled, stored.settings)
            assertEquals(listOf("Skole", "Terapi – æøå 🧠"), stored.settings.busy.map { it.title })
            assertEquals(listOf(false, true), stored.settings.busy.map { it.private })
        }
}
