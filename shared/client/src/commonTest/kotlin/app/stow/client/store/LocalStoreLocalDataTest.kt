package app.stow.client.store

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.RejectReason
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.fullTask
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.settings
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * T-3 local store: what lives only on the phone — the queue of unsent
 * actions (AC-13, AC-14), reject notices (AC-16), local snoozes (AC-24), the
 * account email (AC-9) — and that everything survives a restart (AC-12) and
 * goes on `wipe()` (AC-9).
 */
class LocalStoreLocalDataTest {
    private val now: Instant = Instant.parse("2026-12-14T09:00:00Z")

    private val done = Action.MarkDone("action-done", "task-laundry", MONDAY)
    private val later = Action.PostponeReminder("action-later", "task-dentist", TUESDAY, minutes = 30)
    private val moved = Action.MoveByHand("action-move", "task-laundry", MONDAY, toDate = WEDNESDAY, toTime = null)
    private val added = Action.AddTask("action-add", fullTask)
    private val undo = Action.UndoMoves("action-undo", listOf(1L, 2L))
    private val zone = Action.UpdatePlanSettings("action-settings", settings(timeZone = "Europe/Oslo"))

    // Pending actions

    @Test
    fun `AC-13 pending actions come back in the order they were stored`() =
        storeTest { harness ->
            val store = harness.openStore()

            // Done waits 5 seconds before it may be sent; the others may go now.
            store.addPending(done, notBefore = now + 5.seconds)
            store.addPending(later, notBefore = now)
            store.addPending(moved, notBefore = now)

            assertEquals(
                listOf("action-done", "action-later", "action-move"),
                store.pendingActions().map { it.action.clientActionId },
            )
        }

    @Test
    fun `AC-13 a pending action keeps its whole action and its send time`() =
        storeTest { harness ->
            val store = harness.openStore()
            val actions = listOf(done, later, moved, added, undo, zone)

            actions.forEachIndexed { i, action -> store.addPending(action, notBefore = now + i.seconds) }

            val pending = store.pendingActions()
            assertEquals(actions, pending.map { it.action })
            assertEquals(actions.indices.map { now + it.seconds }, pending.map { it.notBefore })
            assertEquals(List(actions.size) { 0 }, pending.map { it.attempts })
        }

    @Test
    fun `AC-13 each pending action gets a larger sequence number than the one before`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.addPending(done, now)
            store.addPending(later, now)
            store.addPending(moved, now)

            val seqs = store.pendingActions().map { it.seq }
            assertEquals(seqs.sorted(), seqs)
            assertEquals(seqs.size, seqs.toSet().size)
        }

    @Test
    fun `AC-14 deleting a sent action keeps the rest in order`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.addPending(done, now)
            store.addPending(later, now)
            store.addPending(moved, now)

            store.deletePending("action-later")
            store.addPending(added, now)

            assertEquals(
                listOf("action-done", "action-move", "action-add"),
                store.pendingActions().map { it.action.clientActionId },
            )
        }

    @Test
    fun `AC-14 deleting an action that is not queued changes nothing`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.addPending(done, now)

            store.deletePending("action-never-queued")

            assertEquals(listOf(done), store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-14 a failed try counts an attempt and sets the next try time but keeps the order`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.addPending(done, now)
            store.addPending(later, now)

            store.recordAttempt("action-done", nextTry = now + 2.seconds)
            store.recordAttempt("action-done", nextTry = now + 4.seconds)

            val pending = store.pendingActions()
            assertEquals(listOf("action-done", "action-later"), pending.map { it.action.clientActionId })
            assertEquals(2, pending[0].attempts)
            assertEquals(now + 4.seconds, pending[0].notBefore)
            assertEquals(0, pending[1].attempts)
            assertEquals(now, pending[1].notBefore)
        }

    // Notices

    @Test
    fun `AC-16 notices come back in order with reason task and title`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.addNotice(RejectReason.ANCHORED, ActionKind.EDIT_TASK, "task-dentist", "Tandlæge")
            store.addNotice(RejectReason.TASK_NOT_FOUND, ActionKind.MARK_DONE, "task-gone", null)

            val notices = store.notices()
            assertEquals(listOf(RejectReason.ANCHORED, RejectReason.TASK_NOT_FOUND), notices.map { it.reason })
            assertEquals(listOf(ActionKind.EDIT_TASK, ActionKind.MARK_DONE), notices.map { it.actionKind })
            assertEquals(listOf("task-dentist", "task-gone"), notices.map { it.taskId })
            assertEquals(listOf("Tandlæge", null), notices.map { it.taskTitle })
            assertNotEquals(notices[0].id, notices[1].id)
        }

    @Test
    fun `AC-16 a notice for an action without a task keeps its kind and no task`() =
        storeTest { harness ->
            // OQ-14 #91 default: taskless actions (push rest of today, undo moves, plan settings) get a notice too.
            val store = harness.openStore()

            store.addNotice(RejectReason.NOT_APPLICABLE, ActionKind.PUSH_REST_OF_TODAY, taskId = null, taskTitle = null)

            val notice = store.notices().single()
            assertEquals(RejectReason.NOT_APPLICABLE, notice.reason)
            assertEquals(ActionKind.PUSH_REST_OF_TODAY, notice.actionKind)
            assertNull(notice.taskId)
            assertNull(notice.taskTitle)
        }

    @Test
    fun `AC-16 dismissing a notice removes only that notice`() =
        storeTest { harness ->
            val store = harness.openStore()
            val first = store.addNotice(RejectReason.TOO_LATE, ActionKind.EDIT_TASK, "task-laundry", "Vasketøj")
            store.addNotice(RejectReason.NOT_APPLICABLE, ActionKind.EDIT_TASK, "task-dentist", "Tandlæge")

            store.dismissNotice(first)

            assertEquals(listOf("task-dentist"), store.notices().map { it.taskId })
        }

    // Local snooze

    @Test
    fun `AC-24 a later-today snooze is stored for that one occurrence`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.snooze("task-laundry", MONDAY, until = now + 3600.seconds)
            store.snooze("task-laundry", TUESDAY, until = now + 7200.seconds)

            assertEquals(
                setOf(
                    LocalSnooze("task-laundry", MONDAY, now + 3600.seconds),
                    LocalSnooze("task-laundry", TUESDAY, now + 7200.seconds),
                ),
                store.snoozes().toSet(),
            )
        }

    @Test
    fun `AC-24 snoozing the same occurrence again keeps only the new time`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.snooze("task-laundry", MONDAY, until = now + 900.seconds)
            store.snooze("task-laundry", MONDAY, until = now + 1800.seconds)

            assertEquals(listOf(LocalSnooze("task-laundry", MONDAY, now + 1800.seconds)), store.snoozes())
        }

    @Test
    fun `AC-24 clearing a snooze removes only that occurrence`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.snooze("task-laundry", MONDAY, until = now + 900.seconds)
            store.snooze("task-dentist", TUESDAY, until = now + 900.seconds)

            store.clearSnooze("task-laundry", MONDAY)

            assertEquals(listOf("task-dentist"), store.snoozes().map { it.taskId })
        }

    // Account

    @Test
    fun `AC-9 the sync state keeps the signed-in account email`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.setAccountEmail("mia@example.org")

            assertEquals("mia@example.org", store.syncState().accountEmail)
        }

    // Restart

    @Test
    fun `AC-12 the plan and cursor survive closing and reopening the app without network`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            driver.close()

            val reopened = harness.openStore()

            assertCopyEquals(mondaySnapshot, reopened.serverCopy())
            assertEquals(SyncState(cursor = 10, lastPullAt = FIRST_PULL, accountEmail = null), reopened.syncState())
        }

    @Test
    fun `AC-14 the queue survives a restart and new actions go after it`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val before = SqlDelightStore(driver)
            before.addPending(done, now)
            before.addPending(later, now)
            before.addPending(moved, now)
            before.deletePending("action-done")
            before.recordAttempt("action-later", nextTry = now + 2.seconds)
            driver.close()

            val after = harness.openStore()
            after.addPending(added, now)

            val pending = after.pendingActions()
            assertEquals(listOf(later, moved, added), pending.map { it.action })
            assertEquals(1, pending[0].attempts)
            assertEquals(now + 2.seconds, pending[0].notBefore)
        }

    @Test
    fun `AC-16 notices snoozes and the account survive a restart`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val before = SqlDelightStore(driver)
            before.addNotice(RejectReason.ANCHORED, ActionKind.EDIT_TASK, "task-dentist", "Tandlæge")
            before.snooze("task-laundry", MONDAY, until = now + 900.seconds)
            before.setAccountEmail("mia@example.org")
            driver.close()

            val after = harness.openStore()

            assertEquals(listOf("Tandlæge"), after.notices().map { it.taskTitle })
            assertEquals(listOf(LocalSnooze("task-laundry", MONDAY, now + 900.seconds)), after.snoozes())
            assertEquals("mia@example.org", after.syncState().accountEmail)
        }

    // Wipe

    @Test
    fun `AC-9 wipe deletes the plan the cursor the queue the notices and the snoozes`() =
        storeTest { harness ->
            val store = harness.openStore()
            fillEverything(store)

            store.wipe()

            assertEmpty(store)
        }

    @Test
    fun `AC-9 a wiped store stays empty after a restart`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val store = SqlDelightStore(driver)
            fillEverything(store)
            store.wipe()
            driver.close()

            assertEmpty(harness.openStore())
        }

    @Test
    fun `AC-9 after wipe the next sign-in starts again from a full plan`() =
        storeTest { harness ->
            val store = harness.openStore()
            fillEverything(store)
            store.wipe()
            val otherAccountsPlan = feed(cursor = 3, tasks = listOf(StoreFixtures.task("task-other")))

            store.applyFeed(otherAccountsPlan, FeedKind.SNAPSHOT, SECOND_PULL)
            store.addPending(done, now)

            assertCopyEquals(otherAccountsPlan, store.serverCopy())
            assertEquals(3, store.syncState().cursor)
            assertEquals(listOf(done), store.pendingActions().map { it.action })
        }

    private suspend fun fillEverything(store: LocalStore) {
        // T-36 (AC-49): the copy holds view settings too, and wipe deletes them.
        // Slice 004 T-4 (AC-3, AC-20): reminder settings, check-ins and signals are user data too.
        val withViewSettings =
            mondaySnapshot.copy(
                viewSettings = ViewSettingsDto(calendarOn = false),
                reminderSettings = ReminderSettingsDto(followUp = FollowUpLevel.DAILY),
                checkIns = listOf(CheckInDto(CheckInKind.APPOINTMENT, "task-dentist", TUESDAY, CheckInAnswer.YES)),
                signals = listOf(SignalDto(SignalKindDto.KEEPS_SLIDING, "task-laundry", MONDAY)),
            )
        store.applyFeed(withViewSettings, FeedKind.SNAPSHOT, FIRST_PULL)
        store.applyFeed(feed(cursor = 12), FeedKind.CHANGES, SECOND_PULL)
        store.setAccountEmail("mia@example.org")
        store.addPending(done, now)
        store.addPending(later, now)
        store.addNotice(RejectReason.ANCHORED, ActionKind.EDIT_TASK, "task-dentist", "Tandlæge")
        store.snooze("task-laundry", MONDAY, until = now + 900.seconds)
    }

    private suspend fun assertEmpty(store: LocalStore) {
        assertCopyEquals(feed(cursor = 0), store.serverCopy())
        assertNull(store.syncState().cursor, "the cursor should be gone, so the next pull is a full plan")
        assertNull(store.syncState().lastPullAt)
        assertNull(store.syncState().accountEmail)
        assertTrue(store.pendingActions().isEmpty(), "the queue should be empty")
        assertTrue(store.notices().isEmpty(), "the notices should be gone")
        assertTrue(store.snoozes().isEmpty(), "the snoozes should be gone")
    }
}
