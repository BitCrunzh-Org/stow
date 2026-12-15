package app.stow.client.store

import app.stow.api.OccurrenceOverridesDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.occurrence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-35 (spec 003 AC-48, AC-12): the values changed for one time of a task are
 * part of `OccurrenceDto` (`overrides`), so the phone's copy keeps them as the
 * feed sends them, also across a restart, and a later change that clears them
 * clears them in the copy too.
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class LocalStoreOverridesTest {
    private val changed =
        OccurrenceOverridesDto(title = "Tandlæge – tag bussen", energy = 3, durationMinutes = 90, note = "Husk kortet")

    private val edited = occurrence("occ-dentist-tue", "task-dentist", date = TUESDAY).copy(overrides = changed)

    @Test
    fun `AC-48 the copy keeps the values changed for one time from a change feed`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 11, occurrences = listOf(edited)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(edited, store.serverCopy().occurrences.single { it.id == "occ-dentist-tue" })
        }

    @Test
    fun `AC-48 the values changed for one time are still in the copy after the app starts again`() =
        storeTest { harness ->
            harness.openStore().applyFeed(
                feed(cursor = 11, tasks = mondaySnapshot.tasks, occurrences = listOf(edited)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )

            val reopened = harness.openStore()

            assertEquals(
                changed,
                reopened
                    .serverCopy()
                    .occurrences
                    .single()
                    .overrides,
            )
        }

    @Test
    fun `AC-48 a change that makes one time the same as the series again clears its changed values in the copy`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(
                feed(cursor = 11, tasks = mondaySnapshot.tasks, occurrences = listOf(edited)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )

            store.applyFeed(
                feed(cursor = 12, occurrences = listOf(edited.copy(overrides = null))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertNull(
                store
                    .serverCopy()
                    .occurrences
                    .single()
                    .overrides,
            )
        }
}
