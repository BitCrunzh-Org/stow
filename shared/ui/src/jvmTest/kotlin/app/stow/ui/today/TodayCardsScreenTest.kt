package app.stow.ui.today

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.stow.client.views.Today
import app.stow.client.views.TodayCalendar
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.A11yFixtures
import app.stow.ui.CardChecks.LARGEST_FONT_SCALE
import app.stow.ui.CardChecks.assertEasyToHit
import app.stow.ui.CardChecks.assertOnCards
import app.stow.ui.CardChecks.assertReadable
import app.stow.ui.CardChecks.onPhone
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_move_name
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import app.stow.ui.week.DayChoice
import app.stow.ui.week.OpenDayScreen
import app.stow.ui.week.WeekTags
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-41, Today and a day opened from Week (AC-29a, with AC-24, AC-25, AC-37, AC-40 and AC-43): each task on a
 * card of its own with the round tick and a Move button. What Move does is in [TodayMoveFlowTest].
 *
 * API (names chosen here):
 * - [TodayTags.row] is the card itself, on every row of the list. `TodayTags.moveButton(occurrenceId)` is the Move
 *   button, an icon alone, named by the new string `task_move_name` ("Flyt %1$s").
 * - `interface MoveChoiceActions { moveChoice(row: TodayRow); chooseDay(date: LocalDate); closeDayChoice() }` in
 *   `app.stow.ui.week` is taken out of `DayChoiceActions`, which extends it; `TodayActions` extends it too, and
 *   `DayChoiceView` needs no more than that.
 * - `TodayState.dayChoice: DayChoice.Move? = null` is the open choice, shown as in Week with the tags of [WeekTags].
 *
 * Readings:
 * - A row of "Tidligere" that is not Anchored has Move beside the tick and Skip, as it can still be moved.
 * - A row of "Tidligere" and of Done is on a card as well, but whether a tap opens the sheet there is not looked at.
 * - "Apart" is 8 dp between the two, and "a title that can be read" is one with no word broken in two.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class TodayCardsScreenTest {
    private val actions = RecordingTodayActions()
    private val taps: List<String> get() = actions.taps

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
        date: LocalDate = TODAY,
        anchored: Boolean = false,
    ) = TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, anchored)

    private val dentist = row("dentist", "Tandlæge", LocalTime(15, 20))
    private val medicine = row("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val laundry = row("laundry", "Vasketøj")
    private val dishes = row("dishes", "Opvask")
    private val doneRows = listOf(row("done1", "Støvsuge"), row("done2", "Feje"))
    private val yesterday = TODAY.minus(1, DateTimeUnit.DAY)
    private val gym = row("gym", "Træning", date = yesterday)
    private val pills = row("pills", "Vitaminer", date = yesterday, anchored = true)
    private val open = listOf(dentist, medicine, laundry, dishes)
    private val earlier = listOf(gym, pills)

    private val today =
        Today(
            withTime = listOf(dentist, medicine),
            anyTime = listOf(laundry, dishes),
            done = doneRows,
            earlierNotMarked = earlier,
            calendarOn = true,
            calendar = null,
            load = null,
            showPush = false,
            day = TODAY,
        )
    private val unfolded = TodayState(today, doneOpen = true, earlierOpen = true)

    private fun show(
        state: TodayState = unfolded,
        fontScale: Float = 1f,
        theme: SystemTheme = SystemTheme.Light,
        test: ComposeUiTest.() -> Unit,
    ) = onPhone(fontScale, theme, { TodayScreen(state, PushScreenState(), actions) }, test)

    private fun card(row: TodayRow) = TodayTags.row(row.occurrenceId)

    private fun tick(row: TodayRow) = TodayTags.tick(row.occurrenceId)

    private fun move(row: TodayRow) = TodayTags.moveButton(row.occurrenceId)

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `AC-29a each task of Today is on a card of its own in the light and the dark theme`() =
        listOf(SystemTheme.Light, SystemTheme.Dark).forEach { theme ->
            show(theme = theme) {
                listOf(earlier, listOf(dentist, medicine), listOf(laundry, dishes), doneRows).forEach { group ->
                    assertOnCards(group.map { card(it) })
                }
            }
        }

    @Test
    fun `AC-29a an open task has Move and an Anchored one only the tick`() =
        show {
            assertEquals(open + earlier, (open + earlier).filter { has(tick(it)) })
            assertEquals(listOf(dentist, laundry, dishes, gym), (open + earlier).filter { has(move(it)) })
        }

    @Test
    fun `AC-29a a done task has neither the tick nor Move`() =
        show { assertEquals(emptyList(), doneRows.filter { has(tick(it)) || has(move(it)) }) }

    @Test
    fun `AC-29a AC-43 Move is an icon that names the task`() {
        assertEquals("Flyt Vasketøj", runBlocking { getString(Res.string.task_move_name, "Vasketøj") })
        show {
            listOf(dentist, laundry, gym).forEach {
                val button = onNodeWithTag(move(it))
                assertEquals("Flyt ${it.title}", button.screenReaderLabel())
                assertEquals("", button.shownText())
            }
        }
    }

    @Test
    fun `AC-29a Move asks for the day of that task and opens no sheet`() =
        show {
            listOf(laundry, gym).forEach { onNodeWithTag(move(it)).performClick() }
            assertEquals(listOf("move choice occ-laundry", "move choice occ-gym"), taps)
        }

    @Test
    fun `AC-29a AC-37 a tap on the text of the card opens the task sheet`() =
        show {
            onNodeWithText(laundry.title, useUnmergedTree = true).performClick()
            assertEquals(listOf("open task occ-laundry"), taps)
        }

    @Test
    fun `AC-29a the tick and Move are 48 dp and stand apart also at the largest font size`() =
        listOf(1f, LARGEST_FONT_SCALE).forEach { scale ->
            show(fontScale = scale) {
                listOf(dentist, laundry, dishes).forEach { assertEasyToHit(tick(it), move(it)) }
                assertEasyToHit(tick(gym), move(gym), TodayTags.skip(gym.occurrenceId))
            }
        }

    @Test
    fun `AC-29a AC-43 the title keeps its room beside the buttons at the largest font size`() {
        val everything = A11yFixtures.today()
        val full = checkNotNull(everything.today)
        show(everything, LARGEST_FONT_SCALE) {
            (full.withTime + full.anyTime + full.earlierNotMarked).forEach { row ->
                val skip = TodayTags.skip(row.occurrenceId)
                assertReadable(card(row), row.title, listOf(tick(row), move(row), skip).filter { has(it) })
            }
        }
    }

    // ---- The day choice ------------------------------------------------------------

    private val choosing = unfolded.copy(dayChoice = DayChoice.Move(laundry, (1..6).map { day(it) }))

    @Test
    fun `AC-29a the day choice of Week shows over Today and tells which day was chosen`() =
        show(choosing) {
            assertEquals((1..6).toList(), (0..6).filter { has(WeekTags.choose(day(it))) })
            onNodeWithTag(WeekTags.choose(FRIDAY)).performClick()
            assertEquals(listOf("choose $FRIDAY"), taps)
        }

    @Test
    fun `AC-29a the day choice over Today can be closed without a day`() =
        show(choosing) {
            onNodeWithTag(WeekTags.DAY_CHOICE_CLOSE).performClick()
            assertEquals(listOf("close choice"), taps)
        }

    @Test
    fun `AC-29a without Move there is no day choice`() = show { assertEquals(false, has(WeekTags.DAY_CHOICE)) }

    // ---- What was there before -------------------------------------------------------

    @Test
    fun `AC-24 AC-29a a swipe that starts on the text of the card opens Postpone and nothing else`() =
        show {
            onNodeWithText(laundry.title, useUnmergedTree = true).performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(-10f, 0f)) }
                up()
            }
            waitForIdle()
            assertEquals(listOf("postpone occ-laundry"), taps)
        }

    @Test
    fun `AC-26 AC-29a the calendar has no tick and no Move`() {
        val calendar =
            TodayCalendar(LocalTime(7, 0), LocalTime(22, 0), emptyList(), today.withTime, today.anyTime)
        show(TodayState(today.copy(calendar = calendar), calendarShown = true)) {
            assertEquals(true, has(TodayTags.calendarTask(dentist.occurrenceId)))
            assertEquals(emptyList(), open.filter { has(tick(it)) || has(move(it)) })
        }
    }

    // ---- A day opened from Week ------------------------------------------------------

    private val doctor = row("doctor", "Læge", LocalTime(10, 0), THURSDAY)
    private val car = row("car", "Vaske bil", date = THURSDAY)
    private val choir = row("choir", "Kor", date = THURSDAY, anchored = true)
    private val thursday =
        today.copy(
            withTime = listOf(doctor),
            anyTime = listOf(car, choir),
            done = emptyList(),
            earlierNotMarked = emptyList(),
            day = THURSDAY,
        )

    private fun showDay(
        dayChoice: DayChoice.Move? = null,
        test: ComposeUiTest.() -> Unit,
    ) {
        val state = TodayState(thursday, dayChoice = dayChoice)
        onPhone(content = { OpenDayScreen(state, PushScreenState(), actions) {} }, test = test)
    }

    @Test
    fun `AC-29a a day opened from Week has the same cards with tick and Move`() =
        showDay {
            assertOnCards(listOf(car, choir).map { card(it) })
            assertEquals(listOf(doctor, car), listOf(doctor, car, choir).filter { has(move(it)) })
            onNodeWithTag(move(car)).performClick()
            onNodeWithTag(tick(choir)).performClick()
            onNodeWithTag(card(doctor)).performClick()
            assertEquals(listOf("move choice occ-car", "tick occ-choir", "open task occ-doctor"), taps)
        }

    @Test
    fun `AC-29a the day choice shows over a day opened from Week`() =
        showDay(DayChoice.Move(car, listOf(TODAY, FRIDAY))) {
            onNodeWithTag(WeekTags.choose(TODAY)).performClick()
            assertEquals(listOf("choose $TODAY"), taps)
        }
}
