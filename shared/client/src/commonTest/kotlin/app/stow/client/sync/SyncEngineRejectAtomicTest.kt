package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.client.store.CrashOnRejectDriver
import app.stow.client.store.FeedKind
import app.stow.client.store.InjectedFailure
import app.stow.client.store.SqlDelightStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The sync engine records a rejected action in one store transaction (AC-16;
 * review note on PR 92, `LocalStore.rejectPending`): a crash after the
 * server's answer and before both writes are done leaves the action queued
 * and no notice, so sending it again after the restart gives exactly one
 * notice, whichever of the two writes the crash hit.
 */
class SyncEngineRejectAtomicTest {
    private val edit = Action.EditTask("", task("task-laundry", title = "Tøjvask"))

    private fun crashThenRestartGivesOneNotice(failOn: Int) =
        storeTest { harness ->
            val driver = CrashOnRejectDriver(harness.openDriver(), failOn = failOn)
            val store = SqlDelightStore(driver)
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            val before = Phone(store, FakeActionsServer(testScheduler), testScheduler)
            val id = before.queue.enqueue(edit).clientActionId
            before.server.otherwise = rejecting(mapOf(id to RejectReason.NOT_APPLICABLE))

            driver.armed = true
            assertFailsWith<InjectedFailure> { before.engine.sendDue() }

            val after = Phone(harness.openStore(), FakeActionsServer(testScheduler), testScheduler)
            after.server.otherwise = rejecting(mapOf(id to RejectReason.NOT_APPLICABLE))
            after.engine.sendDue()

            assertEquals(listOf(id), after.server.sentIds, "the action is sent again after the restart")
            assertEquals(emptyList(), after.queuedIds())
            val notices = after.store.notices()
            assertEquals(1, notices.size, "exactly one notice for the rejected action")
            assertEquals(RejectReason.NOT_APPLICABLE, notices.single().reason)
            assertEquals("task-laundry", notices.single().taskId)
        }

    @Test
    fun `AC-16 a crash between the two writes of a rejection gives exactly one notice after the restart`() =
        crashThenRestartGivesOneNotice(failOn = 2)

    @Test
    fun `AC-16 a crash on the first write of a rejection gives exactly one notice after the restart`() =
        crashThenRestartGivesOneNotice(failOn = 1)
}
