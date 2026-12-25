package app.stow.ui.today

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.stow.client.views.DayPlace
import app.stow.client.views.Today
import app.stow.client.views.TodayCalendar
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.CardChecks.LARGEST_FONT_SCALE
import app.stow.ui.CardChecks.assertEasyToHit
import app.stow.ui.CardChecks.node
import app.stow.ui.CardChecks.onPhone
import app.stow.ui.LocalShownToHelper
import app.stow.ui.TickChecks.assertTick
import app.stow.ui.TickChecks.has
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_back_to_today
import app.stow.ui.resources.today_day_after
import app.stow.ui.resources.today_day_before
import app.stow.ui.resources.today_not_marked
import app.stow.ui.resources.today_nothing_that_day
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import app.stow.ui.text.dayName
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-44 the date with its arrows on Today, and an earlier day (spec 003 AC-40, with AC-25a, AC-29a, AC-39a and AC-43).
 * Today is Tuesday 15 December 2026.
 *
 * API (names chosen here):
 * - `TodayActions` gains `dayBefore()`, `dayAfter()` and `backToToday()`.
 * - [TodayTags] gains `DAY_TITLE` (the date, a heading), `DAY_BEFORE` and `DAY_AFTER` (the arrows, icons alone),
 *   `BACK_TO_TODAY`, `GROUP_NOT_MARKED` (the heading over an earlier day's tasks that are not marked) and `NOTHING`
 *   (the line on a day with nothing).
 * - Danish strings: `today_day_before`, `today_day_after` (the arrows' names), `today_back_to_today` ("I dag"),
 *   `today_not_marked` ("Ikke markeret") and `today_nothing_that_day`.
 * - The arrows show when `Today.dayBefore` and `Today.dayAfter` are there, and the rest follows `Today.place`.
 *
 * Readings:
 * - The heading has the name of the weekday and the day of the month, as two weeks ahead a name alone is not enough.
 * - An earlier day's groups do not wait for a press, whatever is unfolded in Today.
 * - The line for a day with nothing is only looked at on an earlier day.
 * - How calm the colours and the words are is checked by eye.
 */
@OptIn(ExperimentalTestApi::class)
class TodayOtherDaysScreenTest {
    private val actions = RecordingTodayActions()
    private val taps: List<String> get() = actions.taps
    private val yesterday = day(-1)

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
        date: LocalDate = yesterday,
        anchored: Boolean = false,
    ) = TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, anchored)

    private val pills = row("pills", "Vitaminer", LocalTime(8, 0), anchored = true)
    private val gym = row("gym", "Træning")
    private val vacuum = row("vacuum", "Støvsuge", LocalTime(17, 0))
    private val laundry = row("laundry", "Vasketøj", date = TODAY)

    /** The day [days] from today with nothing on it, and both arrows. */
    private fun emptyDay(days: Int) =
        Today(
            withTime = emptyList(),
            anyTime = emptyList(),
            done = emptyList(),
            earlierNotMarked = emptyList(),
            calendarOn = true,
            calendar = null,
            load = null,
            showPush = false,
            day = day(days),
            dayBefore = day(days - 1),
            dayAfter = day(days + 1),
            place = DayPlace.entries[days.sign + 1],
        )

    private val today = emptyDay(0).copy(anyTime = listOf(laundry), showPush = true)
    private val monday =
        emptyDay(-1).copy(
            earlierNotMarked = listOf(pills, gym),
            done = listOf(vacuum),
            canUntick = setOf(vacuum.occurrenceId),
        )
    private var state by mutableStateOf(TodayState(today))

    private fun show(
        first: Today = today,
        fontScale: Float = 1f,
        test: ComposeUiTest.() -> Unit,
    ) {
        state = TodayState(first)
        onPhone(fontScale, content = { TodayScreen(state, PushScreenState(), actions) }, test = test)
    }

    private fun ComposeUiTest.change(to: Today) {
        state = TodayState(to)
        waitForIdle()
    }

    private fun words(resource: StringResource) = runBlocking { getString(resource) }

    private fun ComposeUiTest.placeOf(tag: String): Rect = node(tag).boundsInRoot

    // ---- The date and its arrows -------------------------------------------------------

    @Test
    fun `AC-40 the date is a heading that says which day it is`() =
        show {
            listOf(-7, -1, 0, 1, 14).forEach { days ->
                change(emptyDay(days))
                val said = onNodeWithTag(TodayTags.DAY_TITLE).shownText()
                val date = day(days)
                assertTrue(words(date.dayOfWeek.dayName()).lowercase() in said.lowercase(), "$date is \"$said\"")
                assertTrue(Regex("""\b${date.day}\b""").containsMatchIn(said), "$date is \"$said\"")
                assertTrue(SemanticsProperties.Heading in node(TodayTags.DAY_TITLE).config)
            }
        }

    @Test
    fun `AC-40 the arrows stand on each side of the date above the day's tasks and go a day back and forward`() =
        show {
            val (before, title, after) =
                listOf(TodayTags.DAY_BEFORE, TodayTags.DAY_TITLE, TodayTags.DAY_AFTER).map { placeOf(it) }
            assertTrue(before.center.x < title.center.x && title.center.x < after.center.x, "$before $title $after")
            val firstTask = placeOf(TodayTags.row(laundry.occurrenceId))
            assertTrue(listOf(before, title, after).all { it.bottom <= firstTask.top })

            onNodeWithTag(TodayTags.DAY_BEFORE).performClick()
            onNodeWithTag(TodayTags.DAY_AFTER).performClick()
            assertEquals(listOf("day before", "day after"), taps)
        }

    @Test
    fun `AC-40 an arrow is gone where there is no day to go to`() =
        show {
            fun arrows() = has(TodayTags.DAY_BEFORE) to has(TodayTags.DAY_AFTER)
            assertEquals(true to true, arrows())
            change(emptyDay(-7).copy(dayBefore = null))
            assertEquals(false to true, arrows())
            change(emptyDay(14).copy(dayAfter = null))
            assertEquals(true to false, arrows())
            change(today.copy(dayBefore = null))
            assertEquals(false to true, arrows())
        }

    @Test
    fun `AC-40 AC-43 the arrows are icons with a name each`() =
        show {
            val names = listOf(TodayTags.DAY_BEFORE, TodayTags.DAY_AFTER).map { onNodeWithTag(it).screenReaderLabel() }
            assertEquals(listOf(Res.string.today_day_before, Res.string.today_day_after).map { words(it) }, names)
            assertEquals(2, names.filter { it.isNotBlank() }.toSet().size)
        }

    @Test
    fun `AC-40 the arrows and I dag are 48 dp and stand apart also at the largest font size`() =
        listOf(1f, LARGEST_FONT_SCALE).forEach { scale ->
            show(monday, scale) {
                assertEasyToHit(TodayTags.DAY_BEFORE, TodayTags.DAY_AFTER, TodayTags.BACK_TO_TODAY)
            }
        }

    @Test
    fun `AC-40 I dag leads back from every other day and is not there on today`() {
        assertEquals("I dag", words(Res.string.today_back_to_today))
        show {
            assertEquals(false, has(TodayTags.BACK_TO_TODAY))
            listOf(monday, emptyDay(3)).forEach {
                change(it)
                assertEquals("I dag", onNodeWithTag(TodayTags.BACK_TO_TODAY).shownText())
                onNodeWithTag(TodayTags.BACK_TO_TODAY).performClick()
            }
            assertEquals(listOf("back to today", "back to today"), taps)
        }
    }

    @Test
    fun `AC-40 I dag stands in the same place on every day also at the largest font size`() =
        listOf(1f, LARGEST_FONT_SCALE).forEach { scale ->
            show(monday, scale) {
                val place = placeOf(TodayTags.BACK_TO_TODAY)
                val others =
                    listOf(emptyDay(-7).copy(dayBefore = null), emptyDay(14).copy(dayAfter = null)) +
                        (-6..13).filter { it != 0 }.map { emptyDay(it) }
                others.forEach {
                    change(it)
                    assertEquals(place, placeOf(TodayTags.BACK_TO_TODAY), "${it.day} at $scale")
                }
            }
        }

    // ---- An earlier day ----------------------------------------------------------------

    @Test
    fun `AC-40 an earlier day has Ikke markeret and then Done and both are open`() {
        assertEquals("Ikke markeret", words(Res.string.today_not_marked))
        show(monday) {
            assertTrue(onNodeWithTag(TodayTags.GROUP_NOT_MARKED).shownText().startsWith("Ikke markeret"))
            assertEquals(false, has(TodayTags.GROUP_EARLIER), "\"Tidligere\" is today's own")
            assertEquals(false, has(TodayTags.GROUP_WITH_TIME) || has(TodayTags.GROUP_ANY_TIME))

            val downwards =
                listOf(TodayTags.GROUP_NOT_MARKED, TodayTags.row(pills.occurrenceId), TodayTags.row(gym.occurrenceId)) +
                    listOf(TodayTags.GROUP_DONE, TodayTags.row(vacuum.occurrenceId))
            val tops = downwards.map { placeOf(it).top }
            assertEquals(tops.sorted(), tops)
            assertTrue("08:00" in onNodeWithTag(TodayTags.row(pills.occurrenceId)).shownText())
        }
    }

    @Test
    fun `AC-40 a task of an earlier day can be ticked skipped moved and opened and an Anchored one has no Move`() =
        show(monday) {
            val id = gym.occurrenceId
            val pressed = listOf(TodayTags.tick(id), TodayTags.skip(id), TodayTags.moveButton(id), TodayTags.row(id))
            pressed.forEach { onNodeWithTag(it).performClick() }
            assertEquals(listOf("tick $id", "skip earlier $id", "move choice $id", "open task $id"), taps)

            assertTrue(has(TodayTags.tick(pills.occurrenceId)) && has(TodayTags.skip(pills.occurrenceId)))
            assertEquals(false, has(TodayTags.moveButton(pills.occurrenceId)))
        }

    @Test
    fun `AC-39a AC-40 the tick of a done task on an earlier day can be taken back`() =
        show(monday) {
            assertTick(TodayTags.tick(vacuum.occurrenceId), vacuum.title, isChecked = true)
            onNodeWithTag(TodayTags.tick(vacuum.occurrenceId)).performClick()
            assertEquals(listOf("untick ${vacuum.occurrenceId}"), taps)
        }

    @Test
    fun `AC-40 an earlier day has the list also when the calendar was shown and no load or push`() =
        show {
            val calendar = TodayCalendar(LocalTime(7, 0), LocalTime(22, 0), emptyList(), emptyList(), listOf(laundry))
            state = TodayState(today.copy(calendar = calendar), calendarShown = true)
            waitForIdle()
            assertTrue(has(TodayTags.CALENDAR) && has(TodayTags.PUSH))

            state = TodayState(monday, calendarShown = true)
            waitForIdle()
            assertTrue(has(TodayTags.row(gym.occurrenceId)))
            val gone = listOf(TodayTags.CALENDAR, TodayTags.SHOW_CALENDAR, TodayTags.LOAD, TodayTags.PUSH)
            assertEquals(emptyList(), gone.filter { has(it) })
        }

    @Test
    fun `AC-40 an earlier day with nothing says so and one with only done tasks does not`() =
        show(emptyDay(-1)) {
            val line = words(Res.string.today_nothing_that_day)
            assertTrue(line.isNotBlank())
            assertEquals(line, onNodeWithTag(TodayTags.NOTHING).shownText())
            assertEquals(false, has(TodayTags.GROUP_NOT_MARKED) || has(TodayTags.GROUP_DONE))

            change(monday.copy(earlierNotMarked = emptyList()))
            assertEquals(false, has(TodayTags.NOTHING) || has(TodayTags.GROUP_NOT_MARKED))
            assertTrue(has(TodayTags.row(vacuum.occurrenceId)))
        }

    // ---- Shown to the helper -----------------------------------------------------------

    @Test
    fun `AC-40 shown to the helper there are no arrows and no I dag`() =
        listOf(today, monday).forEach { shown ->
            val content = TodayState(shown)
            onPhone(
                content = {
                    CompositionLocalProvider(LocalShownToHelper provides true) {
                        TodayScreen(content, PushScreenState(), actions)
                    }
                },
            ) {
                val ways = listOf(TodayTags.DAY_BEFORE, TodayTags.DAY_AFTER, TodayTags.BACK_TO_TODAY)
                assertEquals(emptyList(), ways.filter { has(it) }, "${shown.day}")
            }
        }
}
