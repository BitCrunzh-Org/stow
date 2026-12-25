package app.stow.ui.today

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.stow.client.views.Today
import app.stow.client.views.TodayCalendar
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.CardChecks.LARGEST_FONT_SCALE
import app.stow.ui.CardChecks.assertEasyToHit
import app.stow.ui.CardChecks.assertOnCards
import app.stow.ui.CardChecks.assertReadable
import app.stow.ui.CardChecks.node
import app.stow.ui.CardChecks.onPhone
import app.stow.ui.TickChecks.assertLookDifferent
import app.stow.ui.TickChecks.assertTick
import app.stow.ui.TickChecks.has
import app.stow.ui.TickChecks.nameOf
import app.stow.ui.TickChecks.pressAll
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.OpenDayScreen
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Slice 003 T-43 on the screen of Today and of a day opened from Week (AC-39a, with AC-29a, AC-39 and AC-43): the tick
 * of a task just ticked, and those in Done. What they do is in [TodayTickFlowTest].
 *
 * API (names chosen here):
 * - `TodayRowActions.untick(row: TodayRow)`: a press on a tick that is checked. `TodayActions.tickGone(offer:
 *   UndoOffer)`: 5 seconds after a tick of `TodayState.ticked` came, once for each, whatever Today shows then.
 * - The tick is a checkbox (`Role.Checkbox`) that says whether it is checked. A checked one is named by the new string
 *   `task_unmark_name` ("Fjern markeringen af %1$s som færdig"). It keeps the tag `TodayTags.tick(occurrenceId)`, also
 *   in Done, where only the tasks of `Today.canUntick` have it.
 *
 * Readings:
 * - A task with its tick shown is done, so until the time is over its tick is all that can be pressed on the card: no
 *   Move, Skip, swipe or task sheet. As the card stays in its place nothing moves on it either, so the tick is where
 *   it was for a second press. Whether Move and Skip are turned off or only keep their room is not looked at.
 * - A task in Done that cannot be taken back any more has no tick, as before.
 */
@OptIn(ExperimentalTestApi::class)
class TodayTicksScreenTest {
    private val actions = RecordingTodayActions()
    private val taps: List<String> get() = actions.taps

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
        daysAgo: Int = 0,
    ): TodayRow {
        val date = TODAY.minus(daysAgo, DateTimeUnit.DAY)
        return TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, false)
    }

    private val dentist = row("dentist", "Tandlæge", LocalTime(15, 20))
    private val laundry = row("laundry", "Vasketøj")
    private val dishes = row("dishes", "Opvask")
    private val gym = row("gym", "Træning", LocalTime(9, 0))
    private val vacuum = row("vacuum", "Støvsuge")
    private val sweep = row("sweep", "Feje gulv")
    private val open = listOf(gym, dentist, laundry, dishes)

    private val today =
        Today(
            withTime = listOf(dentist),
            anyTime = listOf(laundry, dishes),
            done = listOf(vacuum, sweep),
            earlierNotMarked = listOf(gym),
            calendarOn = true,
            calendar = TodayCalendar(LocalTime(7, 0), LocalTime(22, 0), emptyList(), listOf(dentist), emptyList()),
            load = null,
            showPush = false,
            day = TODAY,
            canUntick = setOf(vacuum.occurrenceId),
        )
    private var state by mutableStateOf(TodayState(today, doneOpen = true, earlierOpen = true))

    private fun ticked(vararg rows: TodayRow) =
        state.copy(ticked = rows.associate { it.occurrenceId to UndoOffer("mark ${it.occurrenceId}") })

    private fun show(
        fontScale: Float = 1f,
        test: ComposeUiTest.() -> Unit,
    ) = onPhone(fontScale, content = { TodayScreen(state, PushScreenState(), actions) }, test = test)

    private fun card(row: TodayRow) = TodayTags.row(row.occurrenceId)

    private fun tick(row: TodayRow) = TodayTags.tick(row.occurrenceId)

    private fun ComposeUiTest.pass(millis: Long) {
        mainClock.advanceTimeBy(millis)
        waitForIdle()
    }

    // ---- Just ticked -------------------------------------------------------------------

    @Test
    fun `AC-39a AC-43 a tick says whether it is checked and is named by what a press does`() {
        assertEquals("Fjern markeringen af Vasketøj som færdig", nameOf("Vasketøj", isChecked = true))
        state = ticked(laundry, gym)
        show {
            listOf(laundry, gym).forEach { assertTick(tick(it), it.title, isChecked = true) }
            listOf(dentist, dishes).forEach { assertTick(tick(it), it.title, isChecked = false) }
            assertLookDifferent(checked = tick(laundry), unchecked = tick(dishes))
        }
    }

    @Test
    fun `AC-39a a press on the checked tick takes it back and one on another marks that done`() {
        state = ticked(laundry)
        show {
            onNodeWithTag(tick(laundry)).performClick()
            onNodeWithTag(tick(dishes)).performClick()
            assertEquals(listOf("untick occ-laundry", "tick occ-dishes"), taps)
        }
    }

    @Test
    fun `AC-39a nothing moves on the page when a task is ticked`() =
        listOf(1f, LARGEST_FONT_SCALE).forEach { scale ->
            state = state.copy(ticked = emptyMap())
            show(scale) {
                val parts = open.flatMap { listOf(card(it), tick(it)) }

                fun places(): Map<String, Rect> = parts.associateWith { node(it).boundsInRoot }
                val before = places()
                state = ticked(gym, dentist, laundry)
                waitForIdle()
                assertEquals(before, places())
                assertEasyToHit(tick(laundry), tick(dishes))
            }
        }

    @Test
    fun `AC-29a AC-39a a ticked task can only have its tick pressed`() {
        state = ticked(laundry, gym)
        show {
            listOf(laundry, gym).forEach { row ->
                onNodeWithText(row.title, useUnmergedTree = true).performClick()
                pressAll(listOf(TodayTags.moveButton(row.occurrenceId), TodayTags.skip(row.occurrenceId)))
                val others = node(card(row)).config.getOrNull(SemanticsActions.CustomActions)
                assertTrue(others.isNullOrEmpty(), "$others")
            }
            onNodeWithTag(card(laundry)).performTouchInput { swipeLeft() }
            waitForIdle()
            assertEquals(emptyList(), taps)
        }
    }

    // ---- The five seconds --------------------------------------------------------------

    @Test
    fun `AC-39a each tick has its own 5 seconds and is said once`() =
        show {
            state = ticked(laundry)
            pass(3_000)
            state = ticked(laundry, dishes)
            pass(1_900)
            assertEquals(emptyList(), taps)
            pass(200)
            assertEquals(listOf("tick gone mark occ-laundry"), taps)
            pass(2_700)
            assertEquals(1, taps.size)
            pass(400)
            assertEquals(listOf("tick gone mark occ-laundry", "tick gone mark occ-dishes"), taps)
        }

    @Test
    fun `AC-39a one that is taken back is over and ticked again it has 5 new seconds`() =
        show {
            state = ticked(laundry)
            pass(3_000)
            state = ticked()
            pass(500)
            state = state.copy(ticked = mapOf(laundry.occurrenceId to UndoOffer("again")))
            pass(4_500)
            assertEquals(emptyList(), taps)
            pass(1_000)
            assertEquals(listOf("tick gone again"), taps)
        }

    @Test
    fun `AC-39a the time goes on while the calendar shows or the group is folded`() =
        show {
            state = ticked(laundry, gym)
            pass(2_000)
            state = state.copy(earlierOpen = false)
            pass(1_000)
            state = state.copy(calendarShown = true)
            pass(2_100)
            assertEquals(setOf("tick gone mark occ-laundry", "tick gone mark occ-gym"), taps.toSet())
        }

    @Test
    fun `AC-39a AC-43 a day opened from Week has the same ticks`() {
        state = ticked(laundry)
        onPhone(content = { OpenDayScreen(state, PushScreenState(), actions) {} }) {
            assertTick(tick(laundry), laundry.title, isChecked = true)
            onNodeWithTag(tick(laundry)).performClick()
            pass(5_100)
            assertEquals(listOf("untick occ-laundry", "tick gone mark occ-laundry"), taps)
        }
    }

    // ---- In Done -----------------------------------------------------------------------

    @Test
    fun `AC-39a AC-43 a task in Done has its tick checked and a press takes it back`() =
        show {
            assertTick(tick(vacuum), vacuum.title, isChecked = true)
            assertEasyToHit(tick(vacuum))
            onNodeWithTag(tick(vacuum)).performClick()
            assertEquals(listOf("untick occ-vacuum"), taps)
        }

    @Test
    fun `AC-39a one done too long ago to be taken back has no tick`() =
        show {
            assertTrue(has(card(sweep)))
            assertEquals(listOf(vacuum), today.done.filter { has(tick(it)) })
        }

    @Test
    fun `AC-29a AC-39a the card of a done task has no Move and opens nothing`() =
        show {
            today.done.forEach {
                assertEquals(false, has(TodayTags.moveButton(it.occurrenceId)))
                onNodeWithText(it.title, useUnmergedTree = true).performClick()
            }
            assertEquals(emptyList(), taps)
            assertOnCards(today.done.map { card(it) })
        }

    @Test
    fun `AC-39a AC-43 the titles in Done can be read beside the tick at the largest font size`() =
        show(LARGEST_FONT_SCALE) {
            assertEasyToHit(tick(vacuum))
            today.done.forEach { row -> assertReadable(card(row), row.title, listOf(tick(row)).filter { has(it) }) }
        }
}
