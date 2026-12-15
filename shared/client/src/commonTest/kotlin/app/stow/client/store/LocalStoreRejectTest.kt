package app.stow.client.store

import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

/**
 * Recording a rejected action (AC-16; review note on PR 92): the notice and
 * taking the action off the queue are one store transaction, so a crash
 * between the two can never leave a notice for an action that is still queued
 * (which the next send would reject again, giving a second notice) or an
 * action gone without its notice.
 *
 * Required API (named here, the plan gives none):
 * - `LocalStore.rejectPending(clientActionId: String, reason: RejectReason, actionKind: ActionKind,
 *   taskId: String?, taskTitle: String?)` — in one transaction: removes the
 *   pending action and stores one notice for it. When no pending action has
 *   that id (already recorded), it changes nothing and adds no notice. On
 *   failure nothing changes and the error is rethrown.
 */
class LocalStoreRejectTest {
    private val now: Instant = Instant.parse("2026-12-14T09:00:00Z")

    private val done = Action.MarkDone("action-done", "task-laundry", MONDAY)
    private val later = Action.PostponeReminder("action-later", "task-dentist", TUESDAY, minutes = 30)

    private data class Seen(
        val reason: RejectReason,
        val kind: ActionKind,
        val taskId: String?,
        val title: String?,
    )

    private suspend fun LocalStore.seen() = notices().map { Seen(it.reason, it.actionKind, it.taskId, it.taskTitle) }

    /** The server said Monday's laundry Done came too late. */
    private suspend fun LocalStore.rejectLaundryDone() {
        rejectPending("action-done", RejectReason.TOO_LATE, ActionKind.MARK_DONE, "task-laundry", "Vasketøj")
    }

    private suspend fun LocalStore.queuedIds() = pendingActions().map { it.action.clientActionId }

    @Test
    fun `AC-16 rejecting a pending action takes it off the queue and stores one notice for it`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.addPending(done, now)
            store.addPending(later, now)

            store.rejectLaundryDone()

            assertEquals(listOf("action-later"), store.queuedIds())
            assertEquals(
                listOf(Seen(RejectReason.TOO_LATE, ActionKind.MARK_DONE, "task-laundry", "Vasketøj")),
                store.seen(),
            )
        }

    @Test
    fun `AC-16 rejecting an action without a task stores a notice without a task`() =
        storeTest { harness ->
            val store = harness.openStore()
            val push = Action.PushRestOfToday("action-push", MONDAY)
            store.addPending(push, now)

            store.rejectPending("action-push", RejectReason.NOT_APPLICABLE, ActionKind.PUSH_REST_OF_TODAY, null, null)

            assertEquals(emptyList(), store.queuedIds())
            assertEquals(
                listOf(Seen(RejectReason.NOT_APPLICABLE, ActionKind.PUSH_REST_OF_TODAY, null, null)),
                store.seen(),
            )
        }

    @Test
    fun `AC-16 rejecting the same action twice gives only one notice`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.addPending(done, now)

            store.rejectLaundryDone()
            store.rejectLaundryDone()

            assertEquals(1, store.notices().size)
        }

    @Test
    fun `AC-16 rejecting an action that is not queued adds no notice`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.addPending(later, now)

            store.rejectPending("action-gone", RejectReason.TASK_NOT_FOUND, ActionKind.MARK_DONE, "task-laundry", null)

            assertEquals(emptyList(), store.notices())
            assertEquals(listOf("action-later"), store.queuedIds())
        }

    @Test
    fun `AC-16 a crash while recording a rejection keeps the action queued and stores no notice`() =
        storeTest { harness ->
            val driver = CrashOnRejectDriver(harness.openDriver())
            val store = SqlDelightStore(driver)
            store.addPending(done, now)

            driver.armed = true
            assertFailsWith<InjectedFailure> {
                store.rejectLaundryDone()
            }

            // After a restart, on a new driver on the same database.
            val reopened = harness.openStore()
            assertEquals(listOf("action-done"), reopened.queuedIds())
            assertEquals(emptyList(), reopened.notices())
        }

    @Test
    fun `AC-16 a crash on the first write of a rejection changes nothing`() =
        storeTest { harness ->
            val driver = CrashOnRejectDriver(harness.openDriver(), failOn = 1)
            val store = SqlDelightStore(driver)
            store.addPending(done, now)

            driver.armed = true
            assertFailsWith<InjectedFailure> {
                store.rejectLaundryDone()
            }

            val reopened = harness.openStore()
            assertEquals(listOf("action-done"), reopened.queuedIds())
            assertEquals(emptyList(), reopened.notices())
        }
}
