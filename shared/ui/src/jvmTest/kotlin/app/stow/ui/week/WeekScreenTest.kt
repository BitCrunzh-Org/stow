package app.stow.ui.week

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.client.views.HandMove
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.UndoOffer
import app.stow.ui.resources.Res
import app.stow.ui.resources.day_friday
import app.stow.ui.resources.day_monday
import app.stow.ui.resources.day_saturday
import app.stow.ui.resources.day_sunday
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.day_tuesday
import app.stow.ui.resources.day_wednesday
import app.stow.ui.resources.load_full
import app.stow.ui.resources.load_over
import app.stow.ui.resources.load_room_left
import app.stow.ui.resources.undo
import app.stow.ui.resources.waiting_close
import app.stow.ui.resources.waiting_let_go
import app.stow.ui.resources.waiting_place
import app.stow.ui.resources.waiting_since
import app.stow.ui.resources.week_ask_unanchor
import app.stow.ui.resources.week_cancel
import app.stow.ui.resources.week_move_to
import app.stow.ui.resources.week_task_count
import app.stow.ui.resources.week_unanchor_no
import app.stow.ui.resources.week_unanchor_yes
import app.stow.ui.resources.week_waiting
import app.stow.ui.shownText
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-23 Week view and waiting list (spec 003 AC-30, AC-31, AC-32) as Compose UI tests on the JVM target
 * (CI only). The screen is stateless: it shows a `WeekState` (see [WeekFlowTest]) and reports taps.
 *
 * The week: Tuesday 15 to Monday 21 December 2026. Today laundry and medicine at 20:00 (Anchored);
 * Wednesday empty; Thursday the car wash, shopping and grandma's birthday ("Mormor"), full; Friday over.
 *
 * API (names chosen here), package `app.stow.ui.week`:
 * - `interface WeekActions { fun openDay(date: LocalDate); fun drag(occurrenceId: String, toDate: LocalDate);
 *    fun moveChoice(row: TodayRow); fun placeChoice(entry: WaitingEntry); fun chooseDay(date: LocalDate);
 *    fun closeDayChoice(); fun answerUnanchor(yes: Boolean); fun openWaiting(); fun closeWaiting();
 *    fun letGo(entry: WaitingEntry); fun undo(); fun undoGone() }`.
 * - `@Composable fun WeekScreen(state: WeekState, actions: WeekActions)`.
 * - `object WeekTags`: `fun day(date)` (the whole day row, where a dragged task is dropped),
 *   `fun dayHeading(date)` (the row's heading, one merged node with the day's name, task count, load and
 *   birthdays; a tap opens the day), `fun count(date)`, `fun load(date)`, `fun birthdays(date)` (inside
 *   the heading, absent while null or empty), `fun task(occurrenceId)` (a task in a row: dragged with a long
 *   press, and offering "Flyt til …" as a screen reader custom action), `ASK`, `ASK_YES`, `ASK_NO` (the
 *   Anchored question), `DAY_CHOICE`, `fun choose(date)`, `DAY_CHOICE_CLOSE` (the day choice),
 *   `WAITING_LINE`, `WAITING_LIST`, `fun waiting(occurrenceId)` (an entry's title and since when, one merged
 *   node), `fun place(occurrenceId)`, `fun letGo(occurrenceId)`, `WAITING_CLOSE`, `UNDO`.
 * - Danish strings: `day_monday` … `day_sunday` (exist; the day's name and the day choice), plurals
 *   `week_task_count` ("%1$d opgave" / "%1$d opgaver"), `load_room_left`, `load_full`, `load_over` (exist),
 *   `week_move_to` ("Flyt til …", the custom action), `week_ask_unanchor` ("%1$s er forankret. Vil du gøre
 *   den fri og flytte den?"), `week_unanchor_yes` ("Ja, flyt den"), `week_unanchor_no` ("Nej, lad den
 *   blive"), `week_cancel` ("Annuller"), plurals `week_waiting` ("Venter (%1$d)"), `waiting_since` ("Venter
 *   siden %1$s", the date as day/month such as "12/12"; an entry without a known since shows only its title),
 *   `waiting_place` ("Sæt på en dag"), `waiting_let_go`
 *   ("Lad den gå"), `waiting_close` ("Luk"), `undo` (exists).
 *
 * Readings chosen: the day row shows the weekday's name (also for today); a long press then a drag moves a
 * task, and a drop on another day's row reports `drag`; the choice for the move lists the week's other days,
 * the choice for placing a waiting task all seven days (see [WeekFlowTest]); letting go shows the Undo bar.
 */
@OptIn(ExperimentalTestApi::class)
class WeekScreenTest {
    private val recorder = RecordingWeekActions()
    private val taps: List<String> get() = recorder.taps

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private fun row(
        name: String,
        title: String,
        date: LocalDate,
        time: LocalTime? = null,
        anchored: Boolean = false,
    ) = TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, anchored)

    private val laundry = row("laundry", "Vasketøj", TODAY)
    private val medicine = row("medicine", "Medicin", TODAY, LocalTime(20, 0), anchored = true)
    private val car = row("car", "Vaske bil", THURSDAY)
    private val shop = row("shop", "Handle ind", THURSDAY)
    private val grandma = row("grandma", "Mormor", THURSDAY)
    private val bank = row("bank", "Ringe til banken", FRIDAY)

    private val mowing =
        WaitingEntry("occ-mowing", "task-mowing", TODAY, "Slå græs", LocalDateTime(2026, 12, 12, 9, 0))
    private val windows = WaitingEntry("occ-windows", "task-windows", TODAY, "Pudse vinduer", null)

    private fun weekDay(
        offset: Int,
        rows: List<TodayRow> = emptyList(),
        load: LoadLevel? = LoadLevel.ROOM_LEFT,
        birthdays: List<String> = emptyList(),
        withCount: Boolean = true,
    ): WeekDay {
        val date = day(offset)
        return WeekDay(date, date.dayOfWeek, if (withCount) rows.size else null, load, birthdays, rows)
    }

    private fun week(
        waitingCount: Int = 2,
        withCount: Boolean = true,
        withLoad: Boolean = true,
    ): Week {
        fun load(level: LoadLevel) = if (withLoad) level else null
        val days =
            listOf(
                weekDay(0, listOf(medicine, laundry), load(LoadLevel.ROOM_LEFT), withCount = withCount),
                weekDay(1, load = load(LoadLevel.ROOM_LEFT), withCount = withCount),
                weekDay(2, listOf(car, shop, grandma), load(LoadLevel.FULL), listOf("Mormor"), withCount),
                weekDay(3, listOf(bank), load(LoadLevel.OVER), withCount = withCount),
                weekDay(4, load = load(LoadLevel.ROOM_LEFT), withCount = withCount),
                weekDay(5, load = load(LoadLevel.ROOM_LEFT), withCount = withCount),
                weekDay(6, load = load(LoadLevel.ROOM_LEFT), withCount = withCount),
            )
        return Week(days, waitingCount, expiredCount = 0)
    }

    private val waitingList = listOf(mowing, windows)

    private fun ComposeUiTest.show(state: WeekState = WeekState(week(), waiting = waitingList)) {
        setContent { WeekScreen(state, recorder) }
    }

    private val dayNames =
        listOf(
            Res.string.day_tuesday,
            Res.string.day_wednesday,
            Res.string.day_thursday,
            Res.string.day_friday,
            Res.string.day_saturday,
            Res.string.day_sunday,
            Res.string.day_monday,
        )

    // AC-30 rows

    @Test
    fun `AC-30 shows one row per day from today with the day's name`() =
        runComposeUiTest {
            show()

            (0..6).forEach { offset ->
                val heading = onNodeWithTag(WeekTags.dayHeading(day(offset))).shownText()
                assertTrue(text(dayNames[offset]) in heading, "row $offset shows $heading")
            }
        }

    @Test
    fun `AC-30 shows the number of tasks of each day`() =
        runComposeUiTest {
            show()

            val count = onNodeWithTag(WeekTags.count(THURSDAY), useUnmergedTree = true).shownText()
            assertEquals(runBlocking { getPluralString(Res.plurals.week_task_count, 3, 3) }, count)
        }

    @Test
    fun `AC-30 hides the number of tasks while the Tasks per day detail is off`() =
        runComposeUiTest {
            show(WeekState(week(withCount = false)))

            onNodeWithTag(WeekTags.count(THURSDAY), useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `AC-30 shows each day's load as room left full or over in plain words`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.load_room_left), onNodeWithTag(WeekTags.load(WEDNESDAY), true).shownText())
            assertEquals(text(Res.string.load_full), onNodeWithTag(WeekTags.load(THURSDAY), true).shownText())
            assertEquals(text(Res.string.load_over), onNodeWithTag(WeekTags.load(FRIDAY), true).shownText())
        }

    @Test
    fun `AC-30 hides the load while the Day load detail is off`() =
        runComposeUiTest {
            show(WeekState(week(withLoad = false)))

            onNodeWithTag(WeekTags.load(THURSDAY), useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `AC-30 shows birthdays by name on their day only`() =
        runComposeUiTest {
            show()

            assertTrue("Mormor" in onNodeWithTag(WeekTags.birthdays(THURSDAY), useUnmergedTree = true).shownText())
            onNodeWithTag(WeekTags.birthdays(FRIDAY), useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `AC-30 shows each day's tasks in its row`() =
        runComposeUiTest {
            show()

            assertTrue("Vaske bil" in onNodeWithTag(WeekTags.task(car.occurrenceId)).shownText())
            assertTrue("Ringe til banken" in onNodeWithTag(WeekTags.task(bank.occurrenceId)).shownText())
        }

    @Test
    fun `AC-30 tapping a day opens that day`() =
        runComposeUiTest {
            show()

            onNodeWithTag(WeekTags.dayHeading(THURSDAY)).performClick()

            assertEquals(listOf("open $THURSDAY"), taps)
        }

    // AC-31 dragging

    @Test
    fun `AC-31 dragging a task onto another day reports the move`() =
        runComposeUiTest {
            show()
            val from = onNodeWithTag(WeekTags.task(laundry.occurrenceId)).fetchSemanticsNode().boundsInRoot.center
            val to = onNodeWithTag(WeekTags.day(WEDNESDAY)).fetchSemanticsNode().boundsInRoot.center
            val step = (to - from) / DRAG_STEPS.toFloat()

            onNodeWithTag(WeekTags.task(laundry.occurrenceId)).performTouchInput {
                down(center)
                advanceEventTime(LONG_PRESS_MILLIS)
                repeat(DRAG_STEPS) { moveBy(step) }
                up()
            }

            assertEquals(listOf("drag ${laundry.occurrenceId} $WEDNESDAY"), taps)
        }

    @Test
    fun `AC-31 a screen reader can move a task with Flyt til`() =
        runComposeUiTest {
            show()

            val node = onNodeWithTag(WeekTags.task(laundry.occurrenceId)).fetchSemanticsNode()
            val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
            val moveTo = actions.single { it.label == text(Res.string.week_move_to) }
            runOnIdle { moveTo.action() }

            assertEquals(listOf("move choice ${laundry.occurrenceId}"), taps)
        }

    @Test
    fun `AC-31 the move choice lists its days by name and reports the chosen one`() =
        runComposeUiTest {
            val choice = DayChoice.Move(laundry, (1..6).map { day(it) })
            show(WeekState(week(), dayChoice = choice))

            assertEquals(text(Res.string.day_friday), onNodeWithTag(WeekTags.choose(FRIDAY)).shownText())
            onNodeWithTag(WeekTags.choose(TODAY)).assertDoesNotExist()
            onNodeWithTag(WeekTags.choose(FRIDAY)).performClick()

            assertEquals(listOf("choose $FRIDAY"), taps)
        }

    @Test
    fun `AC-31 the day choice can be closed without moving`() =
        runComposeUiTest {
            show(WeekState(week(), dayChoice = DayChoice.Move(laundry, (1..6).map { day(it) })))

            assertEquals(text(Res.string.week_cancel), onNodeWithTag(WeekTags.DAY_CHOICE_CLOSE).shownText())
            onNodeWithTag(WeekTags.DAY_CHOICE_CLOSE).performClick()

            assertEquals(listOf("close choice"), taps)
        }

    private val askMedicine =
        HandMove.AskUnanchor(
            "task-medicine",
            "Medicin",
            Action.MoveByHand("", "task-medicine", TODAY, FRIDAY, LocalTime(20, 0)),
        )

    @Test
    fun `AC-31 an Anchored task asks whether to unanchor it first`() =
        runComposeUiTest {
            show(WeekState(week(), ask = askMedicine))

            assertTrue(text(Res.string.week_ask_unanchor, "Medicin") in onNodeWithTag(WeekTags.ASK).shownText())
            assertEquals(text(Res.string.week_unanchor_yes), onNodeWithTag(WeekTags.ASK_YES).shownText())
            assertEquals(text(Res.string.week_unanchor_no), onNodeWithTag(WeekTags.ASK_NO).shownText())
        }

    @Test
    fun `AC-31 yes to the ask reports yes`() =
        runComposeUiTest {
            show(WeekState(week(), ask = askMedicine))

            onNodeWithTag(WeekTags.ASK_YES).performClick()

            assertEquals(listOf("unanchor true"), taps)
        }

    @Test
    fun `AC-31 no to the ask reports no`() =
        runComposeUiTest {
            show(WeekState(week(), ask = askMedicine))

            onNodeWithTag(WeekTags.ASK_NO).performClick()

            assertEquals(listOf("unanchor false"), taps)
        }

    @Test
    fun `AC-31 without a move under way there is no ask and no day choice`() =
        runComposeUiTest {
            show()

            onNodeWithTag(WeekTags.ASK).assertDoesNotExist()
            onNodeWithTag(WeekTags.DAY_CHOICE).assertDoesNotExist()
        }

    // AC-32 waiting line and list

    @Test
    fun `AC-32 the Waiting line at the bottom shows the count and opens the list`() =
        runComposeUiTest {
            show()

            val line = runBlocking { getPluralString(Res.plurals.week_waiting, 2, 2) }
            assertEquals(line, onNodeWithTag(WeekTags.WAITING_LINE).shownText())
            onNodeWithTag(WeekTags.WAITING_LINE).performClick()

            assertEquals(listOf("open waiting"), taps)
        }

    @Test
    fun `AC-32 the Waiting line sits below the days`() =
        runComposeUiTest {
            show()

            val lastDay = onNodeWithTag(WeekTags.day(day(6))).fetchSemanticsNode().boundsInRoot
            val line = onNodeWithTag(WeekTags.WAITING_LINE).fetchSemanticsNode().boundsInRoot
            assertTrue(line.top >= lastDay.bottom, "the line ($line) is below the last day ($lastDay)")
        }

    @Test
    fun `AC-32 the Waiting line is hidden when nothing waits`() =
        runComposeUiTest {
            show(WeekState(week(waitingCount = 0)))

            onNodeWithTag(WeekTags.WAITING_LINE).assertDoesNotExist()
        }

    @Test
    fun `AC-32 the waiting list is closed until it is opened`() =
        runComposeUiTest {
            show()

            onNodeWithTag(WeekTags.WAITING_LIST).assertDoesNotExist()
        }

    @Test
    fun `AC-32 the waiting list shows each task and since when it has waited`() =
        runComposeUiTest {
            show(WeekState(week(), waitingOpen = true, waiting = waitingList))

            val entry = onNodeWithTag(WeekTags.waiting(mowing.occurrenceId)).shownText()
            assertTrue("Slå græs" in entry, entry)
            assertTrue(text(Res.string.waiting_since, "12/12") in entry, entry)
            val unknown = onNodeWithTag(WeekTags.waiting(windows.occurrenceId)).shownText()
            assertEquals("Pudse vinduer", unknown)
        }

    @Test
    fun `AC-32 a waiting task can be placed on a day`() =
        runComposeUiTest {
            show(WeekState(week(), waitingOpen = true, waiting = waitingList))

            assertEquals(text(Res.string.waiting_place), onNodeWithTag(WeekTags.place(mowing.occurrenceId)).shownText())
            onNodeWithTag(WeekTags.place(mowing.occurrenceId)).performClick()

            assertEquals(listOf("place choice ${mowing.occurrenceId}"), taps)
        }

    @Test
    fun `AC-32 placing a waiting task offers the days of the week and reports the chosen one`() =
        runComposeUiTest {
            val choice = DayChoice.Place(mowing, (0..6).map { day(it) })
            show(WeekState(week(), waitingOpen = true, waiting = waitingList, dayChoice = choice))

            assertEquals(text(Res.string.day_tuesday), onNodeWithTag(WeekTags.choose(TODAY)).shownText())
            onNodeWithTag(WeekTags.choose(THURSDAY)).performClick()

            assertEquals(listOf("choose $THURSDAY"), taps)
        }

    @Test
    fun `AC-32 a waiting task can be let go`() =
        runComposeUiTest {
            show(WeekState(week(), waitingOpen = true, waiting = waitingList))

            val letGo = onNodeWithTag(WeekTags.letGo(mowing.occurrenceId))
            assertEquals(text(Res.string.waiting_let_go), letGo.shownText())
            onNodeWithTag(WeekTags.letGo(mowing.occurrenceId)).performClick()

            assertEquals(listOf("let go ${mowing.occurrenceId}"), taps)
        }

    @Test
    fun `AC-32 the waiting list closes`() =
        runComposeUiTest {
            show(WeekState(week(), waitingOpen = true, waiting = waitingList))

            assertEquals(text(Res.string.waiting_close), onNodeWithTag(WeekTags.WAITING_CLOSE).shownText())
            onNodeWithTag(WeekTags.WAITING_CLOSE).performClick()

            assertEquals(listOf("close waiting"), taps)
        }

    @Test
    fun `AC-32 after letting go an Undo bar shows and takes it back`() =
        runComposeUiTest {
            show(WeekState(week(), waitingOpen = true, waiting = listOf(windows), undo = UndoOffer("action-1")))

            assertEquals(text(Res.string.undo), onNodeWithTag(WeekTags.UNDO).shownText())
            onNodeWithTag(WeekTags.UNDO).performClick()
            mainClock.advanceTimeBy(5_100)

            assertEquals(listOf("undo", "undo gone"), taps)
        }

    private companion object {
        const val DRAG_STEPS = 10
        const val LONG_PRESS_MILLIS = 1_000L
    }
}
