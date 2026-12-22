package app.stow.ui.week

import app.stow.api.Action
import app.stow.client.store.ServerCopy
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Now
import app.stow.planner.LoadLevel
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.day
import app.stow.ui.week.WeekUiFixtures.on
import app.stow.ui.week.WeekUiFixtures.waiting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-23 Week view state holder (spec 003 AC-30, AC-31, AC-32), on the JVM over [FakeQueue] (the real
 * `LocalApply` over a server copy with plan settings). Today is Tuesday 15 December 2026, 15:00 in
 * Copenhagen; each day holds 6 energy points and 5 tasks.
 *
 * The plan: today laundry (open for the day) and medicine at 20:00 (Anchored); Thursday three tasks of
 * 2 energy points (full); two tasks on the waiting list, mowing since Saturday 12 December 09:00 and
 * windows since Monday 14 December 10:30.
 *
 * API (names chosen here), package `app.stow.ui.week`:
 * - `data class WeekState(week: Week? = null, openDay: LocalDate? = null, ask: HandMove.AskUnanchor? = null,
 *    dayChoice: DayChoice? = null, waitingOpen: Boolean = false, waiting: List<WaitingEntry> = emptyList(),
 *    undo: UndoOffer? = null)`: `week` from `WeekModel.of`, null until the plan is loaded; `openDay` the
 *   tapped day shown in the Today layout; `ask` the Anchored question; `dayChoice` the open "Flyt til …"
 *   or "Sæt på en dag" choice; `waiting` from `Lists.waiting`; `undo` reuses `app.stow.ui.next.UndoOffer`.
 * - `sealed interface DayChoice { val days: List<LocalDate> }` with `data class Move(row: TodayRow,
 *    days: List<LocalDate>)` (the week's days but the row's own) and `data class Place(entry: WaitingEntry,
 *    days: List<LocalDate>)` (the week's seven days).
 * - `class WeekFlow(plan: StateFlow<ShownPlan?>, now: () -> Now, enqueue: suspend (Action) -> Action,
 *    cancel: suspend (String) -> Boolean)` with `val state: StateFlow<WeekState>`, `suspend fun refresh()`,
 *   `fun openDay(date: LocalDate)`, `fun closeDay()`, `suspend fun drag(occurrenceId: String,
 *   toDate: LocalDate)` (via `WeekModel.drag`), `suspend fun answerUnanchor(yes: Boolean)`,
 *   `fun moveChoice(row: TodayRow)`, `fun placeChoice(entry: WaitingEntry)`, `suspend fun chooseDay(date:
 *   LocalDate)`, `fun closeDayChoice()`, `fun openWaiting()`, `fun closeWaiting()`, `suspend fun letGo(entry:
 *   WaitingEntry)` (via `Lists.letGo`), `suspend fun undo()`, `fun undoGone()`. Every action works out the
 *   state again itself.
 *
 * Readings chosen: dragging has an accessible alternative ("Flyt til …", a choice of the week's other days)
 * that goes the same way as a drop; placing a waiting task offers the week's seven days; letting a waiting
 * task go is a Skip, so it gets the 5 second Undo of AC-39.
 */
class WeekFlowTest {
    private var now: Now = at(15, 0)

    private val laundry = openTask("laundry", "Vasketøj")
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val car = openTask("car", "Vaske bil").copy(date = THURSDAY)
    private val shop = openTask("shop", "Handle ind").copy(date = THURSDAY)
    private val bank = openTask("bank", "Ringe til banken").copy(date = THURSDAY)
    private val mowing = openTask("mowing", "Slå græs")
    private val windows = openTask("windows", "Pudse vinduer")

    private val mowingSince = LocalDateTime(2026, 12, 12, 9, 0)
    private val windowsSince = LocalDateTime(2026, 12, 14, 10, 30)

    private fun plan(): ServerCopy =
        copyWith(
            tasks = listOf(laundry, medicine, car, shop, bank, mowing, windows),
            occurrences =
                listOf(
                    occurrenceOf(laundry),
                    occurrenceOf(medicine),
                    on(car, THURSDAY),
                    on(shop, THURSDAY),
                    on(bank, THURSDAY),
                    waiting(mowing, mowingSince),
                    waiting(windows, windowsSince),
                ),
        )

    private lateinit var queue: FakeQueue

    private fun flowOver(copy: ServerCopy = plan()): WeekFlow {
        queue = FakeQueue(copy) { now }
        return WeekFlow(queue.plan, { now }, queue::enqueue, queue::cancel)
    }

    private fun WeekFlow.week(): Week = assertNotNull(state.value.week)

    private fun WeekFlow.dayOf(date: LocalDate): WeekDay = week().days.single { it.date == date }

    private fun WeekFlow.titlesOn(date: LocalDate): List<String> = dayOf(date).rows.map { it.title }

    private fun WeekFlow.row(title: String): TodayRow = week().days.flatMap { it.rows }.single { it.title == title }

    private fun WeekFlow.entry(title: String): WaitingEntry = state.value.waiting.single { it.title == title }

    private fun move(
        name: String,
        id: String,
        to: LocalDate,
        time: LocalTime? = null,
    ) = Action.MoveByHand(id, "task-$name", TODAY, to, time)

    // AC-30 rows and tapping a day

    @Test
    fun `AC-30 before the plan is loaded there is no week`() =
        runBlocking {
            val noPlan = MutableStateFlow<ShownPlan?>(null)
            val flow = WeekFlow(noPlan, { now }, { it }, { false })
            flow.refresh()

            assertNull(flow.state.value.week)
        }

    @Test
    fun `AC-30 shows today and the next 6 days with each day's tasks`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertEquals((0..6).map { day(it) }, flow.week().days.map { it.date })
            assertEquals(setOf("Vasketøj", "Medicin"), flow.titlesOn(TODAY).toSet())
            assertEquals(setOf("Vaske bil", "Handle ind", "Ringe til banken"), flow.titlesOn(THURSDAY).toSet())
        }

    @Test
    fun `AC-30 tapping a day opens it and going back shows the week again`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.openDay(THURSDAY)
            assertEquals(THURSDAY, flow.state.value.openDay)

            flow.closeDay()
            assertNull(flow.state.value.openDay)
        }

    // AC-31 dragging

    @Test
    fun `AC-31 dragging a task to another day moves it by hand`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.drag("occ-laundry", FRIDAY)

            assertEquals(listOf<Action>(move("laundry", "action-1", FRIDAY)), queue.enqueued)
            assertTrue("Vasketøj" in flow.titlesOn(FRIDAY))
            assertFalse("Vasketøj" in flow.titlesOn(TODAY))
        }

    @Test
    fun `AC-31 moves by hand also onto a day over its capacity`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            assertEquals(LoadLevel.FULL, flow.dayOf(THURSDAY).load)

            flow.drag("occ-laundry", THURSDAY)

            assertEquals(listOf<Action>(move("laundry", "action-1", THURSDAY)), queue.enqueued)
            assertTrue("Vasketøj" in flow.titlesOn(THURSDAY))
            assertEquals(LoadLevel.OVER, flow.dayOf(THURSDAY).load)
        }

    @Test
    fun `AC-31 dropping a task on its own day sends nothing`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.drag("occ-laundry", TODAY)

            assertEquals(emptyList(), queue.enqueued)
            assertNull(flow.state.value.ask)
        }

    @Test
    fun `AC-31 dragging an Anchored task asks to unanchor it first and sends nothing yet`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.drag("occ-medicine", FRIDAY)

            val ask = assertNotNull(flow.state.value.ask)
            assertEquals("Medicin", ask.title)
            assertEquals(emptyList(), queue.enqueued)
            assertTrue("Medicin" in flow.titlesOn(TODAY))
        }

    @Test
    fun `AC-31 yes to the ask sends Unanchor and then the move`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.drag("occ-medicine", FRIDAY)

            flow.answerUnanchor(yes = true)

            assertEquals(
                listOf(
                    Action.Unanchor("action-1", "task-medicine"),
                    move("medicine", "action-2", FRIDAY, LocalTime(20, 0)),
                ),
                queue.enqueued,
            )
            assertNull(flow.state.value.ask)
            assertTrue("Medicin" in flow.titlesOn(FRIDAY))
        }

    @Test
    fun `AC-31 no to the ask leaves the Anchored task where it is`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.drag("occ-medicine", FRIDAY)

            flow.answerUnanchor(yes = false)

            assertEquals(emptyList(), queue.enqueued)
            assertNull(flow.state.value.ask)
            assertTrue("Medicin" in flow.titlesOn(TODAY))
        }

    @Test
    fun `AC-31 the move choice offers the week's other days`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.moveChoice(flow.row("Vasketøj"))

            val choice = assertIs<DayChoice.Move>(flow.state.value.dayChoice)
            assertEquals("occ-laundry", choice.row.occurrenceId)
            assertEquals((1..6).map { day(it) }, choice.days)
        }

    @Test
    fun `AC-31 choosing a day in the move choice moves the task by hand like a drop`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.moveChoice(flow.row("Vasketøj"))

            flow.chooseDay(FRIDAY)

            assertEquals(listOf<Action>(move("laundry", "action-1", FRIDAY)), queue.enqueued)
            assertNull(flow.state.value.dayChoice)
            assertTrue("Vasketøj" in flow.titlesOn(FRIDAY))
        }

    @Test
    fun `AC-31 choosing a day for an Anchored task asks to unanchor it first`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.moveChoice(flow.row("Medicin"))

            flow.chooseDay(FRIDAY)

            assertEquals(
                "Medicin",
                flow.state.value.ask
                    ?.title,
            )
            assertNull(flow.state.value.dayChoice)
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-31 closing the move choice sends nothing`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.moveChoice(flow.row("Vasketøj"))

            flow.closeDayChoice()

            assertNull(flow.state.value.dayChoice)
            assertEquals(emptyList(), queue.enqueued)
        }

    // AC-32 waiting list

    @Test
    fun `AC-32 counts the waiting tasks and lists them with since when the longest waiting first`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertEquals(2, flow.week().waitingCount)
            assertEquals(
                listOf("Slå græs", "Pudse vinduer"),
                flow.state.value.waiting
                    .map { it.title },
            )
            assertEquals(
                listOf(mowingSince, windowsSince),
                flow.state.value.waiting
                    .map { it.waitingSince },
            )
        }

    @Test
    fun `AC-32 the waiting list opens and closes`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            assertFalse(flow.state.value.waitingOpen)

            flow.openWaiting()
            assertTrue(flow.state.value.waitingOpen)

            flow.closeWaiting()
            assertFalse(flow.state.value.waitingOpen)
        }

    @Test
    fun `AC-32 with nothing waiting the count is 0 so the line hides`() =
        runBlocking {
            val flow = flowOver(copyWith(listOf(laundry), listOf(occurrenceOf(laundry))))
            flow.refresh()

            assertEquals(0, flow.week().waitingCount)
            assertEquals(emptyList(), flow.state.value.waiting)
        }

    @Test
    fun `AC-32 placing a waiting task offers the week's seven days`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openWaiting()

            flow.placeChoice(flow.entry("Slå græs"))

            val choice = assertIs<DayChoice.Place>(flow.state.value.dayChoice)
            assertEquals("occ-mowing", choice.entry.occurrenceId)
            assertEquals((0..6).map { day(it) }, choice.days)
        }

    @Test
    fun `AC-32 places a waiting task on the chosen day by hand`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openWaiting()
            flow.placeChoice(flow.entry("Slå græs"))

            flow.chooseDay(FRIDAY)

            assertEquals(listOf<Action>(move("mowing", "action-1", FRIDAY)), queue.enqueued)
            assertNull(flow.state.value.dayChoice)
            assertEquals(
                listOf("Pudse vinduer"),
                flow.state.value.waiting
                    .map { it.title },
            )
            assertEquals(1, flow.week().waitingCount)
            assertTrue("Slå græs" in flow.titlesOn(FRIDAY))
        }

    @Test
    fun `AC-32 lets a waiting task go by skipping it with an Undo`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openWaiting()

            flow.letGo(flow.entry("Slå græs"))

            assertEquals(listOf<Action>(Action.MarkSkipped("action-1", "task-mowing", TODAY)), queue.enqueued)
            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
            assertEquals(
                listOf("Pudse vinduer"),
                flow.state.value.waiting
                    .map { it.title },
            )
        }

    @Test
    fun `AC-32 Undo after letting go puts the task back on the waiting list`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.letGo(flow.entry("Slå græs"))

            flow.undo()

            assertNull(flow.state.value.undo)
            assertEquals(
                listOf("Slå græs", "Pudse vinduer"),
                flow.state.value.waiting
                    .map { it.title },
            )
            assertEquals(emptyList(), queue.unsentActions)
        }

    @Test
    fun `AC-32 when the Undo time is over the task stays let go`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.letGo(flow.entry("Slå græs"))

            flow.undoGone()

            assertNull(flow.state.value.undo)
            assertEquals(
                listOf("Pudse vinduer"),
                flow.state.value.waiting
                    .map { it.title },
            )
        }

    // Carry-over from the PR 115 review: the waiting list does not stay open, empty, once nothing waits.

    private fun oneWaiting(): ServerCopy {
        val occurrences = listOf(occurrenceOf(laundry), waiting(mowing, mowingSince))
        return copyWith(listOf(laundry, mowing), occurrences)
    }

    @Test
    fun `AC-32 letting the last waiting task go closes the waiting list and keeps the Undo`() =
        runBlocking {
            val flow = flowOver(oneWaiting())
            flow.refresh()
            flow.openWaiting()

            flow.letGo(flow.entry("Slå græs"))

            assertEquals(emptyList(), flow.state.value.waiting)
            assertFalse(flow.state.value.waitingOpen)
            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
        }

    @Test
    fun `AC-32 placing the last waiting task on a day closes the waiting list`() =
        runBlocking {
            val flow = flowOver(oneWaiting())
            flow.refresh()
            flow.openWaiting()
            flow.placeChoice(flow.entry("Slå græs"))

            flow.chooseDay(FRIDAY)

            assertEquals(0, flow.week().waitingCount)
            assertFalse(flow.state.value.waitingOpen)
        }
}
