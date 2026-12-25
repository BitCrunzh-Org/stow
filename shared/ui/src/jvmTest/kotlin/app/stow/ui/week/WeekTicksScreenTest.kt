package app.stow.ui.week

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.ui.CardChecks.LARGEST_FONT_SCALE
import app.stow.ui.CardChecks.assertEasyToHit
import app.stow.ui.CardChecks.node
import app.stow.ui.CardChecks.onPhone
import app.stow.ui.TickChecks.assertLookDifferent
import app.stow.ui.TickChecks.assertTick
import app.stow.ui.TickChecks.pressAll
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Slice 003 T-43 on the screen of Week (AC-39a, with AC-29a, AC-31, AC-39 and AC-43): the tick of a task just ticked.
 *
 * API (names chosen here): `WeekActions` gains `untick(row: TodayRow)` and `tickGone(offer: UndoOffer)`, as Today does,
 * and `WeekScreen` shows `WeekState.ticked`. The readings are those of `TodayTicksScreenTest`: a ticked card has its
 * tick alone to press, does not open or drag, and keeps everything on it in its place.
 */
@OptIn(ExperimentalTestApi::class)
class WeekTicksScreenTest {
    private val actions = RecordingWeekActions()
    private val taps: List<String> get() = actions.taps

    private fun row(
        name: String,
        title: String,
        date: LocalDate = TODAY,
    ) = TodayRow("occ-$name", "task-$name", date, date, null, title, 2, 30, null, Priority.NORMAL, false)

    private val laundry = row("laundry", "Vasketøj")
    private val dishes = row("dishes", "Opvask")
    private val car = row("car", "Vaske bil", THURSDAY)
    private val rows = listOf(laundry, dishes, car)

    private var state by mutableStateOf(
        WeekState(
            Week(
                (0..6).map { offset ->
                    val date = day(offset)
                    WeekDay(date, date.dayOfWeek, null, null, emptyList(), rows.filter { it.date == date })
                },
                waitingCount = 0,
                expiredCount = 0,
            ),
        ),
    )

    private fun ticked(vararg rows: TodayRow) =
        state.copy(ticked = rows.associate { it.occurrenceId to UndoOffer("mark ${it.occurrenceId}") })

    private fun show(
        fontScale: Float = 1f,
        test: ComposeUiTest.() -> Unit,
    ) = onPhone(fontScale, content = { WeekScreen(state, actions) }, test = test)

    private fun card(row: TodayRow) = WeekTags.task(row.occurrenceId)

    private fun tick(row: TodayRow) = WeekTags.tick(row.occurrenceId)

    private fun ComposeUiTest.pass(millis: Long) {
        mainClock.advanceTimeBy(millis)
        waitForIdle()
    }

    @Test
    fun `AC-39a AC-43 a ticked card shows its tick checked and a press takes it back`() {
        state = ticked(car)
        show {
            assertTick(tick(car), car.title, isChecked = true)
            assertTick(tick(laundry), laundry.title, isChecked = false)
            assertLookDifferent(checked = tick(car), unchecked = tick(laundry))
            onNodeWithTag(tick(car)).performClick()
            onNodeWithTag(tick(laundry)).performClick()
            assertEquals(listOf("untick occ-car", "done occ-laundry"), taps)
        }
    }

    @Test
    fun `AC-39a nothing moves on the page when a task is ticked`() =
        listOf(1f, LARGEST_FONT_SCALE).forEach { scale ->
            state = state.copy(ticked = emptyMap())
            show(scale) {
                fun places() = rows.flatMap { listOf(card(it), tick(it)) }.associateWith { node(it).boundsInRoot }
                val before = places()
                state = ticked(laundry, car)
                waitForIdle()
                assertEquals(before, places())
                assertEasyToHit(tick(laundry), tick(dishes))
            }
        }

    @Test
    fun `AC-29a AC-39a a ticked task can only have its tick pressed`() {
        state = ticked(laundry)
        show {
            val title = onNodeWithText(laundry.title, useUnmergedTree = true)
            title.performClick()
            pressAll(listOf(WeekTags.moveButton(laundry.occurrenceId)))
            val others = node(card(laundry)).config.getOrNull(SemanticsActions.CustomActions)
            assertTrue(others.isNullOrEmpty(), "$others")

            val from = title.fetchSemanticsNode().boundsInRoot.center
            val step = (node(WeekTags.day(THURSDAY)).boundsInRoot.center - from) / DRAG_STEPS.toFloat()
            title.performTouchInput {
                down(center)
                advanceEventTime(LONG_PRESS_MILLIS)
                repeat(DRAG_STEPS) { moveBy(step) }
                up()
            }
            assertEquals(emptyList(), taps)
        }
    }

    @Test
    fun `AC-39a each tick has its own 5 seconds and is said once`() =
        show {
            state = ticked(laundry)
            pass(3_000)
            state = ticked(laundry, car)
            pass(1_900)
            assertEquals(emptyList(), taps)
            pass(200)
            assertEquals(listOf("tick gone mark occ-laundry"), taps)
            pass(3_100)
            assertEquals(listOf("tick gone mark occ-laundry", "tick gone mark occ-car"), taps)
        }

    @Test
    fun `AC-32 AC-39a the time goes on while the waiting list is open`() =
        show {
            state = ticked(laundry).copy(waitingOpen = true)
            pass(5_100)
            assertEquals(listOf("tick gone mark occ-laundry"), taps)
        }

    private companion object {
        const val DRAG_STEPS = 10
        const val LONG_PRESS_MILLIS = 1_000L
    }
}
