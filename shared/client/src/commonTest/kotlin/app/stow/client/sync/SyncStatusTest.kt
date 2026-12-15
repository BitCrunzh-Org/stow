package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * T-9 the sync status behind the quiet line (plan 003 "sync/SyncEngine.kt";
 * spec 003 AC-17, logic only — the words are T-16): the line shows while
 * actions have waited to be sent for more than 1 minute, or the last
 * successful pull is more than 15 minutes old; otherwise nothing is shown.
 *
 * Required API (named here; the plan names only `SyncStatus`):
 * - `sealed interface SyncStatus { data object Quiet; data class Behind(val lastPullAt: Instant?,
 *   val waitingChanges: Int) }` — [Behind] carries what the line says:
 *   "Not synced since <lastPullAt> · <waitingChanges> changes waiting".
 * - `suspend fun SyncEngine.status(): SyncStatus` — from the store and the
 *   clock's now. An action waits from when it was made; every unsent action
 *   counts as a change waiting.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen is virtual time 0;
 * the phone has Monday's plan and pulls successfully at 10:00.
 */
class SyncStatusTest {
    /** A phone with Monday's plan that has just pulled at virtual time 0. */
    private suspend fun TestScope.pulledPhone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        val phone = Phone(store, FakeActionsServer(testScheduler), testScheduler)
        phone.engine.pull()
        return phone
    }

    private val renameLaundry = Action.EditTask("", task("task-laundry", title = "Tøjvask"))
    private val laterDentist = Action.PostponeReminder("", "task-dentist", TUESDAY, minutes = 30)
    private val moveLaundry = Action.MoveByHand("", "task-laundry", MONDAY, TUESDAY, null)

    @Test
    fun `AC-17 shows nothing right after a successful pull with nothing waiting`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())

            assertEquals(SyncStatus.Quiet, phone.engine.status())
        }

    @Test
    fun `AC-17 shows nothing when the last pull is exactly 15 minutes old`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())

            advanceTimeBy(15.minutes)

            assertEquals(SyncStatus.Quiet, phone.engine.status())
        }

    @Test
    fun `AC-17 shows the last pull time when the last pull is more than 15 minutes old`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())

            advanceTimeBy(15.minutes + 1.milliseconds)

            assertEquals(SyncStatus.Behind(lastPullAt = SYNC_START, waitingChanges = 0), phone.engine.status())
        }

    @Test
    fun `AC-17 a failed pull does not count as a successful one`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())
            advanceTimeBy(10.minutes)
            phone.server.thenPull(pullConnectionLost)
            phone.engine.pull()

            advanceTimeBy(5.minutes + 1.seconds)

            assertEquals(SyncStatus.Behind(lastPullAt = SYNC_START, waitingChanges = 0), phone.engine.status())
        }

    @Test
    fun `AC-17 shows nothing while a change has waited exactly 1 minute`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())
            phone.engine.enqueue(renameLaundry)

            advanceTimeBy(1.minutes)

            assertEquals(SyncStatus.Quiet, phone.engine.status())
        }

    @Test
    fun `AC-17 shows the changes waiting once one has waited more than 1 minute`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())
            phone.engine.enqueue(renameLaundry)

            advanceTimeBy(1.minutes + 1.milliseconds)

            assertEquals(SyncStatus.Behind(lastPullAt = SYNC_START, waitingChanges = 1), phone.engine.status())
        }

    @Test
    fun `AC-17 counts every change waiting once the oldest has waited more than 1 minute`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            advanceTimeBy(50.seconds)
            phone.engine.enqueue(laterDentist)
            phone.engine.enqueue(moveLaundry)

            advanceTimeBy(11.seconds)

            assertEquals(SyncStatus.Behind(lastPullAt = SYNC_START, waitingChanges = 3), phone.engine.status())
        }

    @Test
    fun `AC-17 shows nothing while only new changes wait`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())
            advanceTimeBy(5.minutes)

            phone.engine.enqueue(renameLaundry)
            advanceTimeBy(30.seconds)

            assertEquals(SyncStatus.Quiet, phone.engine.status())
        }

    @Test
    fun `AC-17 shows both when changes wait and the last pull is old`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            phone.engine.enqueue(laterDentist)

            advanceTimeBy(20.minutes)

            assertEquals(SyncStatus.Behind(lastPullAt = SYNC_START, waitingChanges = 2), phone.engine.status())
        }

    @Test
    fun `AC-17 shows nothing again after a sync that sent everything and pulled`() =
        storeTest { harness ->
            val phone = pulledPhone(harness.openStore())
            phone.engine.enqueue(renameLaundry)
            advanceTimeBy(20.minutes)

            phone.engine.syncNow()

            assertEquals(SyncStatus.Quiet, phone.engine.status())
        }
}
