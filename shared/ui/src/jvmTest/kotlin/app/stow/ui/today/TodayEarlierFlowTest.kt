package app.stow.ui.today

import app.stow.api.Action
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-26 marking "Earlier, not marked" (spec 003 AC-40, with AC-39's Undo; Tasks "Task status and repetition"
 * rule 4): the folded group's rows can be marked done or skipped. On the JVM over [FakeQueue] (the real
 * `LocalApply` over a server copy with the default plan settings, late marking 7 days back). Which occurrences
 * are in the group is `TodayModel`'s job (T-12, tested in `shared/client`).
 *
 * Today is Tuesday 15 December 2026, 15:00 in Copenhagen. Gym ("Træning") was left Planned yesterday, Monday
 * 14 December. Laundry ("Vasketøj") was planned for Saturday 12 December and moved to Sunday 13 December, where
 * it was left Planned. Medicine ("Medicin", Anchored) was Missed on Monday.
 *
 * API (names chosen here): `TodayFlow` gains `suspend fun skipEarlier(row: TodayRow)`, which sends `MarkSkipped`
 * for the row's task and repeat date with the Undo bar, as Skip does in the Postpone sheet. Done on an earlier
 * row is the round tick, `TodayFlow.tick(row)` (T-21), which sends `MarkDone` for the row's repeat date.
 * A `TOO_LATE` rejection becomes a notice through the sync engine (AC-16; tested in `shared/client`
 * `SyncEngineSendTest` and `LocalStoreRejectTest`).
 */
class TodayEarlierFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val now: Now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())

    private val monday: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)
    private val sunday: LocalDate = TODAY.minus(2, DateTimeUnit.DAY)
    private val saturday: LocalDate = TODAY.minus(3, DateTimeUnit.DAY)

    private val gym = openTask("gym", "Træning")
    private val laundry = openTask("laundry", "Vasketøj")
    private val medicine = openTask("medicine", "Medicin").copy(anchored = true)

    private lateinit var queue: FakeQueue

    private fun flow(): TodayFlow {
        val occurrences =
            listOf(
                occurrenceOf(gym).copy(repeatDate = monday, date = monday),
                occurrenceOf(laundry).copy(repeatDate = saturday, date = sunday, moveCount = 1),
                occurrenceOf(medicine, OccurrenceStatus.MISSED).copy(repeatDate = monday, date = monday),
            )
        queue = FakeQueue(copyWith(listOf(gym, laundry, medicine), occurrences)) { now }
        return TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
    }

    private fun TodayFlow.today(): Today = assertNotNull(state.value.today)

    private fun TodayFlow.earlier(title: String): TodayRow = today().earlierNotMarked.first { it.title == title }

    private fun TodayFlow.earlierTitles(): Set<String> =
        today()
            .earlierNotMarked
            .map { it.title }
            .toSet()

    @Test
    fun `AC-40 the earlier rows are there to be marked`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            assertEquals(setOf("Træning", "Vasketøj", "Medicin"), flow.earlierTitles())
        }

    @Test
    fun `AC-40 Tidligere is closed when Today opens even with rows in it`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            assertTrue(flow.earlierTitles().isNotEmpty())
            assertFalse(flow.state.value.earlierOpen)
        }

    @Test
    fun `AC-40 Tidligere opened on one visit is closed again when Today opens next time`() =
        runBlocking<Unit> {
            val first = flow()
            first.refresh()
            first.toggleEarlier()
            assertTrue(first.state.value.earlierOpen)

            val next = TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
            next.refresh()

            assertFalse(next.state.value.earlierOpen)
        }

    @Test
    fun `AC-40 the tick on an earlier row marks it done for its repeat date and then it leaves the group`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            flow.tick(flow.earlier("Vasketøj"))
            flow.tickGone(UndoOffer("action-1"))

            assertEquals(listOf<Action>(Action.MarkDone("action-1", laundry.id, saturday)), queue.enqueued)
            assertEquals(setOf("Træning", "Medicin"), flow.earlierTitles())
        }

    @Test
    fun `AC-40 a Missed Anchored task can be marked done late`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            flow.tick(flow.earlier("Medicin"))
            flow.tickGone(UndoOffer("action-1"))

            assertEquals(listOf<Action>(Action.MarkDone("action-1", medicine.id, monday)), queue.enqueued)
            assertEquals(setOf("Træning", "Vasketøj"), flow.earlierTitles())
        }

    @Test
    fun `AC-39 marking an earlier row done offers Undo`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            flow.tick(flow.earlier("Træning"))

            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
        }

    @Test
    fun `AC-40 Skip on an earlier row skips it for its repeat date and it leaves the group`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            flow.skipEarlier(flow.earlier("Vasketøj"))

            assertEquals(listOf<Action>(Action.MarkSkipped("action-1", laundry.id, saturday)), queue.enqueued)
            assertEquals(setOf("Træning", "Medicin"), flow.earlierTitles())
        }

    @Test
    fun `AC-39 skipping an earlier row offers Undo`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            flow.skipEarlier(flow.earlier("Træning"))

            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
        }

    @Test
    fun `AC-39 Undo of a late Skip brings the row back into the group`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()
            flow.skipEarlier(flow.earlier("Træning"))

            flow.undo()

            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(setOf("Træning", "Vasketøj", "Medicin"), flow.earlierTitles())
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-39 Undo of a late Done brings the row back into the group`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()
            flow.tick(flow.earlier("Medicin"))

            flow.undo()

            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(setOf("Træning", "Vasketøj", "Medicin"), flow.earlierTitles())
        }

    @Test
    fun `AC-40 when every earlier row is marked the group is empty and so hidden`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.refresh()

            flow.tick(flow.earlier("Træning"))
            flow.skipEarlier(flow.earlier("Vasketøj"))
            flow.tick(flow.earlier("Medicin"))
            listOf("action-1", "action-3").forEach { flow.tickGone(UndoOffer(it)) }

            assertEquals(emptyList(), flow.today().earlierNotMarked)
        }
}
