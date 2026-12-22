package app.stow.client.store

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.EntityKind
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.api.Tombstone
import app.stow.api.toDomain
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.CheckIn
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInAnswer.YES
import app.stow.domain.CheckInKind
import app.stow.domain.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Slice 004 T-4 (spec 004 AC-20, AC-18; plan 004 "The change feed carries
 * ... check-in answers like view settings"): the phone keeps the check-in
 * answers and dismissals and the planner's signals the change feed sends, so
 * a question answered or dismissed on one phone is never asked again on
 * another, and the keeps-sliding question can be built on the phone.
 *
 * Required API (beyond slice 003's store):
 * - `ServerCopy.checkIns: List<CheckInDto> = emptyList()` and
 *   `ServerCopy.signals: List<SignalDto> = emptyList()`, after
 *   `reminderSettings`.
 * - `applyFeed`: a snapshot replaces every stored check-in and signal with the
 *   feed's (the full plan carries all of them); changes add the new ones and
 *   keep the rest. A check-in is one per key (kind, task or none, day): one
 *   for a key already stored replaces it. The same signal (kind, task, day)
 *   is kept once. Tombstones for tasks, occurrences, moves and settings leave
 *   check-ins and signals alone. `wipe()` deletes them (sign-out).
 *
 * Check-ins hold only a task id, a day and enums, never task text (design
 * §8). Store tests run on the JVM target only (see `storeTest`).
 */
class LocalStoreCheckInsTest {
    private val wentToDentist = CheckInDto(CheckInKind.APPOINTMENT, "task-dentist", TUESDAY, CheckInAnswer.YES)
    private val dentistDismissed = CheckInDto(CheckInKind.APPOINTMENT, "task-dentist", TUESDAY, answer = null)
    private val keepLaundry = CheckInDto(CheckInKind.KEEPS_SLIDING, "task-laundry", MONDAY, CheckInAnswer.KEEP)
    private val mondayHeavier = CheckInDto(CheckInKind.DAY_FEELING, null, MONDAY, CheckInAnswer.HEAVIER)
    private val tuesdayLighter = CheckInDto(CheckInKind.DAY_FEELING, null, TUESDAY, CheckInAnswer.LIGHTER)

    private val laundrySliding = SignalDto(SignalKindDto.KEEPS_SLIDING, "task-laundry", MONDAY)
    private val dentistSliding = SignalDto(SignalKindDto.KEEPS_SLIDING, "task-dentist", WEDNESDAY)

    // Check-ins

    @Test
    fun `AC-20 a new store has no check-ins and no signals`() =
        storeTest { harness ->
            val copy = harness.openStore().serverCopy()

            assertEquals(emptyList(), copy.checkIns)
            assertEquals(emptyList(), copy.signals)
        }

    @Test
    fun `AC-20 a snapshot stores every check-in answer and dismissal it carries`() =
        storeTest { harness ->
            val store = harness.openStore()
            val all = listOf(wentToDentist, keepLaundry, mondayHeavier)

            store.applyFeed(mondaySnapshot.copy(checkIns = all), FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(all.toSet(), store.serverCopy().checkIns.toSet())
        }

    @Test
    fun `AC-20 a dismissed question is stored as dismissed`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(dentistDismissed)), FeedKind.SNAPSHOT, FIRST_PULL)

            val stored = store.serverCopy().checkIns.single()
            assertEquals(dentistDismissed, stored)
            assertTrue(stored.dismissed)
        }

    @Test
    fun `AC-20 stored check-ins read back as domain check-ins`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(
                mondaySnapshot.copy(checkIns = listOf(wentToDentist, mondayHeavier)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )
            val stored = store.serverCopy().checkIns

            val domain = stored.map { it.toDomain() }.toSet()

            val expected =
                setOf(
                    CheckIn(CheckInKind.APPOINTMENT, TaskId("task-dentist"), TUESDAY, CheckInAnswer.YES),
                    CheckIn(CheckInKind.DAY_FEELING, null, MONDAY, CheckInAnswer.HEAVIER),
                )
            assertEquals(expected, domain)
        }

    @Test
    fun `AC-20 a snapshot replaces the stored check-ins`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(wentToDentist)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                mondaySnapshot.copy(cursor = 20, checkIns = listOf(keepLaundry)),
                FeedKind.SNAPSHOT,
                SECOND_PULL,
            )

            assertEquals(listOf(keepLaundry), store.serverCopy().checkIns)
        }

    @Test
    fun `AC-20 a snapshot without check-ins leaves the copy without check-ins`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(wentToDentist)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(mondaySnapshot.copy(cursor = 20), FeedKind.SNAPSHOT, SECOND_PULL)

            assertEquals(emptyList(), store.serverCopy().checkIns)
        }

    @Test
    fun `AC-20 changes add new check-ins and keep the stored ones`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(wentToDentist)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, checkIns = listOf(keepLaundry)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(setOf(wentToDentist, keepLaundry), store.serverCopy().checkIns.toSet())
        }

    @Test
    fun `AC-20 changes without check-ins keep the stored check-ins`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(wentToDentist)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, tasks = listOf(task("task-gym"))), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(listOf(wentToDentist), store.serverCopy().checkIns)
        }

    @Test
    fun `AC-20 a check-in for a question already stored is kept once`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(dentistDismissed)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, checkIns = listOf(wentToDentist)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(listOf(wentToDentist), store.serverCopy().checkIns, "the server's answer for that key")
        }

    @Test
    fun `AC-20 the day question for the same day is kept once also without a task`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(mondayHeavier)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, checkIns = listOf(mondayHeavier)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(listOf(mondayHeavier), store.serverCopy().checkIns)
        }

    @Test
    fun `AC-20 the day question on two days is two check-ins`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(mondayHeavier)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, checkIns = listOf(tuesdayLighter)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(setOf(mondayHeavier, tuesdayLighter), store.serverCopy().checkIns.toSet())
        }

    @Test
    fun `AC-20 the same question about two tasks or two kinds is two check-ins`() =
        storeTest { harness ->
            val store = harness.openStore()
            val otherTask = wentToDentist.copy(taskId = "task-laundry")
            val otherKind = CheckInDto(CheckInKind.KEEPS_SLIDING, "task-dentist", TUESDAY, CheckInAnswer.LET_GO)

            store.applyFeed(
                mondaySnapshot.copy(checkIns = listOf(wentToDentist, otherTask, otherKind)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )

            assertEquals(setOf(wentToDentist, otherTask, otherKind), store.serverCopy().checkIns.toSet())
        }

    @Test
    fun `AC-20 tombstones for tasks occurrences moves and settings keep the check-ins and signals`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(
                mondaySnapshot.copy(checkIns = listOf(wentToDentist), signals = listOf(laundrySliding)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )

            store.applyFeed(
                feed(
                    cursor = 12,
                    tombstones =
                        listOf(
                            Tombstone(EntityKind.OCCURRENCE, "occ-dentist-wed"),
                            Tombstone(EntityKind.MOVE, "2"),
                            Tombstone(EntityKind.SETTINGS, "settings"),
                        ),
                ),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(listOf(wentToDentist), store.serverCopy().checkIns)
            assertEquals(listOf(laundrySliding), store.serverCopy().signals)
        }

    @Test
    fun `AC-20 the stored check-ins are still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(
                mondaySnapshot.copy(checkIns = listOf(wentToDentist, mondayHeavier)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )
            driver.close()

            val reopened = harness.openStore().serverCopy()

            assertEquals(setOf(wentToDentist, mondayHeavier), reopened.checkIns.toSet())
        }

    @Test
    fun `AC-20 check-ins that fail half-way leave the earlier check-ins and cursor`() =
        storeTest { harness ->
            val driver = FailingDriver(harness.openDriver())
            val store = SqlDelightStore(driver)
            store.applyFeed(mondaySnapshot.copy(checkIns = listOf(wentToDentist)), FeedKind.SNAPSHOT, FIRST_PULL)
            val changes = feed(cursor = 12, checkIns = listOf(keepLaundry, mondayHeavier, tuesdayLighter))

            driver.failFromWrite = 2
            assertFailsWith<InjectedFailure> { store.applyFeed(changes, FeedKind.CHANGES, SECOND_PULL) }
            driver.failFromWrite = null

            assertEquals(listOf(wentToDentist), store.serverCopy().checkIns)
            assertEquals(10, store.syncState().cursor)
        }

    // Signals

    @Test
    fun `AC-18 a snapshot stores the keeps-sliding signals it carries`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(
                mondaySnapshot.copy(signals = listOf(laundrySliding, dentistSliding)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )

            assertEquals(setOf(laundrySliding, dentistSliding), store.serverCopy().signals.toSet())
        }

    @Test
    fun `AC-18 a snapshot replaces the stored signals`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(signals = listOf(laundrySliding)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                mondaySnapshot.copy(cursor = 20, signals = listOf(dentistSliding)),
                FeedKind.SNAPSHOT,
                SECOND_PULL,
            )

            assertEquals(listOf(dentistSliding), store.serverCopy().signals)
        }

    @Test
    fun `AC-18 changes add new signals and keep the stored ones`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(signals = listOf(laundrySliding)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, signals = listOf(dentistSliding)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(setOf(laundrySliding, dentistSliding), store.serverCopy().signals.toSet())
        }

    @Test
    fun `AC-18 the same signal sent twice is kept once`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(signals = listOf(laundrySliding)), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, signals = listOf(laundrySliding)), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(listOf(laundrySliding), store.serverCopy().signals)
        }

    @Test
    fun `AC-18 the stored signals are still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(
                mondaySnapshot.copy(signals = listOf(laundrySliding)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )
            driver.close()

            assertEquals(listOf(laundrySliding), harness.openStore().serverCopy().signals)
        }

    // Sign-out and the queue

    @Test
    fun `AC-20 sign-out deletes the stored check-ins and signals`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(
                mondaySnapshot.copy(checkIns = listOf(wentToDentist), signals = listOf(laundrySliding)),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )

            store.wipe()

            assertEquals(emptyList(), store.serverCopy().checkIns)
            assertEquals(emptyList(), store.serverCopy().signals)
        }

    @Test
    fun `AC-20 a stored AnswerCheckIn comes back from the queue as sent also as a dismissal`() =
        storeTest { harness ->
            val store = harness.openStore()
            val answer = Action.AnswerCheckIn("action-yes", CheckInKind.APPOINTMENT, "task-dentist", TUESDAY, YES)
            val dismissal = Action.AnswerCheckIn("action-dismiss", CheckInKind.DAY_FEELING, null, MONDAY, null)

            store.addPending(answer, notBefore = FIRST_PULL)
            store.addPending(dismissal, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(answer, dismissal), store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-20 AnswerCheckIn has its own action kind`() {
        val action: Action = Action.AnswerCheckIn("a", CheckInKind.DAY_FEELING, null, MONDAY, CheckInAnswer.AS_PLANNED)

        assertEquals(ActionKind.ANSWER_CHECK_IN, action.kind)
    }
}
