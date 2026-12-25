package app.stow.client.store

import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.mondaySnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-21b the latest push's Undo kept in the phone's store (spec 003 AC-29; #26 answer 6: a push can be undone
 * for the rest of the same day), so it survives an app restart.
 *
 * Required API (names chosen here), in `store/LocalStore.kt`, kept in `Stow.sq` (changed in place, no `.sqm`):
 * - `data class KeptPush(val clientActionId: String, val date: LocalDate, val lastMoveIdBefore: Long)`: the
 *   push's queued action id (to take it back while unsent), its day, and the highest move id in the plan the
 *   push was confirmed on (the push's moves are its Push moves from that day above this id, as in T-21).
 *   Ids and a day only: no task text is stored.
 * - `suspend fun keptPush(): KeptPush?`, `suspend fun keepPush(push: KeptPush)` (replaces the one kept: only the
 *   latest push is undoable), `suspend fun forgetPush()`.
 * - `wipe()` (sign-out, AC-9) forgets it; `applyFeed` never touches it.
 */
class LocalStoreKeptPushTest {
    private val push = KeptPush(clientActionId = "action-push", date = MONDAY, lastMoveIdBefore = 2)

    @Test
    fun `AC-29 no push is kept in a new store`() =
        storeTest { harness ->
            val store = harness.openStore()

            assertNull(store.keptPush())
        }

    @Test
    fun `AC-29 the kept push comes back after a restart`() =
        storeTest { harness ->
            val first = harness.openDriver()
            SqlDelightStore(first).keepPush(push)
            first.close()

            val reopened = harness.openStore()

            assertEquals(push, reopened.keptPush())
        }

    @Test
    fun `AC-29 a newer push replaces the kept one`() =
        storeTest { harness ->
            val store = harness.openStore()
            val newer = KeptPush(clientActionId = "action-push-2", date = TUESDAY, lastMoveIdBefore = 7)
            store.keepPush(push)

            store.keepPush(newer)

            assertEquals(newer, store.keptPush())
        }

    @Test
    fun `AC-29 a forgotten push is gone also after a restart`() =
        storeTest { harness ->
            val first = harness.openDriver()
            val store = SqlDelightStore(first)
            store.keepPush(push)
            store.forgetPush()
            first.close()

            assertNull(harness.openStore().keptPush())
        }

    @Test
    fun `AC-29 AC-9 sign-out forgets the kept push`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.keepPush(push)

            store.wipe()

            assertNull(store.keptPush())
        }

    @Test
    fun `AC-29 a full plan pulled from the server keeps the kept push`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.keepPush(push)

            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, SECOND_PULL)

            assertEquals(push, store.keptPush())
        }
}
