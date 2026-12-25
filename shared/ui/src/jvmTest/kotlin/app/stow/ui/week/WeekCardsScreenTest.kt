package app.stow.ui.week

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.ui.A11yFixtures
import app.stow.ui.CardChecks.LARGEST_FONT_SCALE
import app.stow.ui.CardChecks.assertEasyToHit
import app.stow.ui.CardChecks.assertOnCards
import app.stow.ui.CardChecks.assertReadable
import app.stow.ui.CardChecks.node
import app.stow.ui.CardChecks.onPhone
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_mark_done
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-41 in Week (AC-29a, with AC-31, AC-37 and AC-43): each task on a card of its own with a round tick and a
 * Move button. What the tick does is in [WeekDoneFlowTest]; Move opens the day choice that was there already.
 *
 * API (names chosen here): [WeekTags.task] is the card itself, and [WeekTags] gains `tick(occurrenceId)` and
 * `moveButton(occurrenceId)`. `WeekActions` gains `fun done(row: TodayRow)`; Move is `moveChoice(row)`. The names are
 * those of Today: `today_mark_done` and `task_move_name`.
 *
 * Reading: an Anchored task can still be dragged and moved by the screen reader's action, and is then asked about as
 * before (AC-31); it only has no Move button.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class WeekCardsScreenTest {
    private val actions = RecordingWeekActions()
    private val taps: List<String> get() = actions.taps

    private fun row(
        name: String,
        title: String,
        date: LocalDate = TODAY,
        time: LocalTime? = null,
        anchored: Boolean = false,
    ) = TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, anchored)

    private val medicine = row("medicine", "Medicin", time = LocalTime(20, 0), anchored = true)
    private val laundry = row("laundry", "Vasketøj")
    private val dishes = row("dishes", "Opvask")
    private val car = row("car", "Vaske bil", THURSDAY)
    private val rows = listOf(medicine, laundry, dishes, car)

    private val week =
        WeekState(
            Week(
                (0..6).map { offset ->
                    val date = day(offset)
                    val ofDay = rows.filter { it.date == date }
                    WeekDay(date, date.dayOfWeek, ofDay.size, null, emptyList(), ofDay)
                },
                waitingCount = 0,
                expiredCount = 0,
            ),
        )

    private fun show(
        state: WeekState = week,
        fontScale: Float = 1f,
        theme: SystemTheme = SystemTheme.Light,
        test: ComposeUiTest.() -> Unit,
    ) = onPhone(fontScale, theme, { WeekScreen(state, actions) }, test)

    private fun card(row: TodayRow) = WeekTags.task(row.occurrenceId)

    private fun tick(row: TodayRow) = WeekTags.tick(row.occurrenceId)

    private fun move(row: TodayRow) = WeekTags.moveButton(row.occurrenceId)

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `AC-29a each task of a day is on a card of its own in the light and the dark theme`() =
        listOf(SystemTheme.Light, SystemTheme.Dark).forEach { theme ->
            show(theme = theme) { assertOnCards(listOf(medicine, laundry, dishes).map { card(it) }) }
        }

    @Test
    fun `AC-29a every task has the tick and all but the Anchored one have Move`() =
        show {
            assertEquals(rows, rows.filter { has(tick(it)) })
            assertEquals(rows - medicine, rows.filter { has(move(it)) })
        }

    @Test
    fun `AC-29a AC-43 the tick and Move are icons that name the task`() =
        show {
            listOf(laundry, car).forEach {
                val done = runBlocking { getString(Res.string.today_mark_done, it.title) }
                assertEquals(done, onNodeWithTag(tick(it)).screenReaderLabel())
                assertEquals("Flyt ${it.title}", onNodeWithTag(move(it)).screenReaderLabel())
                assertEquals("", onNodeWithTag(tick(it)).shownText() + onNodeWithTag(move(it)).shownText())
            }
        }

    @Test
    fun `AC-29a AC-37 the tick marks done and Move asks for the day and the rest of the card opens the sheet`() =
        show {
            onNodeWithTag(tick(car)).performClick()
            onNodeWithTag(move(car)).performClick()
            onNodeWithText(car.title, useUnmergedTree = true).performClick()
            assertEquals(listOf("done occ-car", "move choice occ-car", "open task occ-car"), taps)
        }

    @Test
    fun `AC-29a the tick and Move are 48 dp and stand apart also at the largest font size`() =
        listOf(1f, LARGEST_FONT_SCALE).forEach { scale ->
            show(fontScale = scale) { (rows - medicine).forEach { assertEasyToHit(tick(it), move(it)) } }
        }

    @Test
    fun `AC-29a AC-43 the title keeps its room beside the buttons at the largest font size`() {
        val everything = A11yFixtures.week()
        show(everything, LARGEST_FONT_SCALE) {
            // The title of the car wash has a word that is wider than the phone at this size.
            listOf(A11yFixtures.medicine, A11yFixtures.laundry).forEach { row ->
                assertReadable(card(row), row.title, listOf(tick(row), move(row)).filter { has(it) })
            }
        }
    }

    @Test
    fun `AC-29a AC-31 a long press on the text of the card still drags the task to another day`() =
        show {
            val title = onNodeWithText(laundry.title, useUnmergedTree = true)
            val from = title.fetchSemanticsNode().boundsInRoot.center
            val step = (node(WeekTags.day(THURSDAY)).boundsInRoot.center - from) / DRAG_STEPS.toFloat()
            title.performTouchInput {
                down(center)
                advanceEventTime(LONG_PRESS_MILLIS)
                repeat(DRAG_STEPS) { moveBy(step) }
                up()
            }
            assertEquals(listOf("drag occ-laundry $THURSDAY"), taps)
        }

    private companion object {
        const val DRAG_STEPS = 10
        const val LONG_PRESS_MILLIS = 1_000L
    }
}
