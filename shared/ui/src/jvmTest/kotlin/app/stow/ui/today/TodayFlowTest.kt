package app.stow.ui.today

import app.stow.api.Action
import app.stow.client.store.DriverFactory
import app.stow.client.store.ServerCopy
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.ShownPlan
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import app.stow.domain.Priority
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.NextFlow
import app.stow.ui.next.PostponeSheet
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.next.UndoOffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-21 Today list state holder (spec 003 AC-25, with AC-24 and AC-39), on the
 * JVM over [FakeQueue] (the real `LocalApply` over a server copy with plan
 * settings). Today is Tuesday 15 December 2026, 15:00 in Copenhagen.
 *
 * API (names chosen here), package `app.stow.ui.today`:
 * - `data class TodayState(today: Today? = null, doneOpen: Boolean = false, earlierOpen: Boolean = false,
 *    postpone: PostponeSheet? = null, undo: UndoOffer? = null, problem: NextProblem? = null)`, reusing
 *   `PostponeSheet`, `UndoOffer` and `NextProblem` from `app.stow.ui.next`; `today` null until the plan is loaded.
 * - `class TodayFlow(plan: StateFlow<ShownPlan?>, now: () -> Now, enqueue: suspend (Action) -> Action,
 *    cancel: suspend (String) -> Boolean, snoozes: SnoozeKeeper)`, wired like `NextFlow`, with
 *   `val state: StateFlow<TodayState>`, `suspend fun refresh()`, `suspend fun tick(row: TodayRow)`,
 *   `suspend fun undo()`, `fun undoGone()`, `fun toggleDone()`, `fun toggleEarlier()`,
 *   `fun openPostpone(row: TodayRow)`, `fun closePostpone()`, `suspend fun later(minutes: Int)`,
 *   `suspend fun pickTime(time: LocalTime)`, `suspend fun anotherDay()`, `suspend fun skip()`.
 *   Every action works out the state again itself.
 *
 * Readings chosen: the Postpone sheet behaves as in the Next view (AC-24), so its rules are shared with
 * `NextFlow` (suggested: extract them); Done and Earlier ("Tidligere", T-27d) start folded.
 */
class TodayFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private var now: Now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())

    private val dentist = fixedTask("dentist", "Tandlæge", LocalTime(15, 20))
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val laundry = openTask("laundry", "Vasketøj")
    private val dishes = openTask("dishes", "Opvask", priority = Priority.HIGH)

    private lateinit var queue: FakeQueue

    private fun flowOver(copy: ServerCopy = copyOf(dentist, medicine, laundry, dishes)): TodayFlow {
        queue = FakeQueue(copy) { now }
        return TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
    }

    private fun TodayFlow.today(): Today = assertNotNull(state.value.today)

    private fun TodayFlow.row(title: String): TodayRow {
        val shown = today()
        return (shown.withTime + shown.anyTime).first { it.title == title }
    }

    private fun List<TodayRow>.titles() = map { it.title }

    @Test
    fun `AC-25 before the plan is loaded there is no list`() =
        runBlocking {
            val noPlan = MutableStateFlow<ShownPlan?>(null)
            val flow = TodayFlow(noPlan, { now }, { it }, { false }, StoredSnoozes(store, zone))
            flow.refresh()

            assertNull(flow.state.value.today)
        }

    @Test
    fun `AC-25 groups today as Nu og senere and Any time today`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            val today = flow.today()
            assertEquals(listOf("Tandlæge", "Medicin"), today.withTime.titles())
            assertEquals(listOf("Opvask", "Vasketøj"), today.anyTime.titles())
        }

    @Test
    fun `AC-25 the timed task the Next view shows stays in Nu og senere at its time`() =
        runBlocking {
            val flow = flowOver(copyOf(medicine, dentist))
            val next = NextFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
            flow.refresh()
            next.refresh()

            val shownByNext = assertNotNull(assertNotNull(next.state.value.next).task)
            assertEquals("Tandlæge", shownByNext.title)
            assertEquals(listOf("Tandlæge", "Medicin"), flow.today().withTime.titles())
        }

    @Test
    fun `AC-25 the task the Next view shows stays in the group its time puts it in`() =
        runBlocking {
            val flow = flowOver(copyOf(medicine, laundry, dishes))
            val next = NextFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
            flow.refresh()
            next.refresh()

            val shownByNext = assertNotNull(assertNotNull(next.state.value.next).task)
            val today = flow.today()
            val group = if (shownByNext.time == null) today.anyTime else today.withTime
            assertTrue(group.any { it.occurrenceId == shownByNext.occurrenceId })
            assertEquals(listOf("Medicin"), today.withTime.titles())
            assertEquals(listOf("Opvask", "Vasketøj"), today.anyTime.titles())
        }

    @Test
    fun `AC-25 AC-25a Done and Tidligere start folded when Today opens and open and close on a tap`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            assertEquals(false to false, flow.state.value.doneOpen to flow.state.value.earlierOpen)

            flow.toggleDone()
            flow.toggleEarlier()
            assertEquals(true to true, flow.state.value.doneOpen to flow.state.value.earlierOpen)

            flow.toggleDone()
            assertEquals(false, flow.state.value.doneOpen)
        }

    @Test
    fun `AC-25 the tick marks the row Done, offers Undo and moves it to Done when the time is over`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.tick(flow.row("Vasketøj"))

            assertEquals(Action.MarkDone("action-1", laundry.id, TODAY), queue.enqueued.single())
            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
            flow.tickGone(UndoOffer("action-1"))
            assertEquals(listOf("Vasketøj"), flow.today().done.titles())
        }

    @Test
    fun `AC-39 Undo after a tick takes the Done back and the row returns`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.tick(flow.row("Vasketøj"))

            flow.undo()

            assertEquals(emptyList(), queue.unsentActions)
            assertTrue("Vasketøj" in flow.today().anyTime.titles())
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-39 Undo after the 5 second hold keeps the Done and the bar goes`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.tick(flow.row("Vasketøj"))
            queue.holdOver = true

            flow.undo()

            assertEquals(listOf("Vasketøj"), flow.today().done.titles())
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-25 swiping a row opens the Postpone sheet for that row with its choices`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.openPostpone(flow.row("Medicin"))

            val sheet: PostponeSheet = assertNotNull(flow.state.value.postpone)
            assertEquals("Medicin", sheet.row.title)
            assertEquals(false, sheet.choices.pickATime, "an Anchored task gets no picked time")
            assertNull(sheet.choices.anotherDay, "an Anchored task gets no Another day")
        }

    @Test
    fun `AC-24 Another day from the Today list postpones that row and closes the sheet`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openPostpone(flow.row("Vasketøj"))

            flow.anotherDay()

            val sent = assertIs<Action.PostponeToAnotherDay>(queue.enqueued.single())
            assertEquals(laundry.id, sent.taskId)
            assertNull(flow.state.value.postpone)
        }

    @Test
    fun `AC-24 Another day on an Anchored row sends nothing`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openPostpone(flow.row("Medicin"))

            flow.anotherDay()

            assertEquals(emptyList(), queue.enqueued)
        }
}
