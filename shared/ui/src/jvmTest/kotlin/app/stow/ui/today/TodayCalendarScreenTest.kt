package app.stow.ui.today

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stow.client.views.BusyItem
import app.stow.client.views.Today
import app.stow.client.views.TodayCalendar
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.load_full
import app.stow.ui.resources.load_over
import app.stow.ui.resources.load_room_left
import app.stow.ui.resources.today_add_at
import app.stow.ui.resources.today_busy
import app.stow.ui.resources.today_push
import app.stow.ui.resources.today_show_calendar
import app.stow.ui.resources.today_show_list
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-22 Today calendar and load (spec 003 AC-26, AC-27, with AC-28 for the push button) as Compose UI tests
 * on the JVM target (CI only). The screen is stateless: it shows a `TodayState` (see [TodayCalendarFlowTest])
 * and reports taps to `TodayActions`.
 *
 * The calendar here: Tuesday 15 December 2026, awake 07:00 to 22:00; school ("Skole") 08:00 to 14:00 with
 * rest until 15:00; a busy block without a title 18:00 to 19:00 without rest; the dentist at 16:00
 * (45 minutes) and medicine at 20:00; laundry and dishes open for the day.
 *
 * API (names chosen here), package `app.stow.ui.today`:
 * - `TodayActions` gains `fun showCalendar(shown: Boolean)` (the switch) and
 *   `fun addAt(day: LocalDate, time: LocalTime)` (an empty slot; the add sheet itself is T-25, so the app
 *   wires it to the add sheet once that exists).
 * - `TodayState.calendarShown: Boolean = false`; `Today.day: LocalDate` (shared/client).
 * - The calendar shows when `calendarShown` is true, `Today.calendarOn` is true and `Today.calendar` is not
 *   null; otherwise the list shows. The switch shows only when the calendar can show.
 * - `TodayTags`: `SHOW_LIST`, `SHOW_CALENDAR` (the two choices of the switch, each with the selected state),
 *   `CALENDAR` (the timeline), `OPEN_STRIP`, `LOAD` (the load bar), `fun slot(time: LocalTime)` (an empty slot
 *   starting at [time]), `fun busy(start: LocalTime)` and `fun rest(start: LocalTime)` (a busy block and its
 *   shaded rest, by the block's start), `fun calendarTask(occurrenceId: String)` (a fixed-time task on the
 *   timeline). Every tagged item merges its texts into one node, as a screen reader reads it.
 * - New Danish strings: `today_show_list` ("Liste"), `today_show_calendar` ("Kalender"), `today_busy`
 *   ("Optaget", a busy block without a title, AC-41), `today_add_at` ("Tilføj en opgave kl. %1$s", the
 *   screen reader label of an empty slot). The load bar reuses `load_room_left`, `load_full` and `load_over`.
 *
 * Readings chosen: empty slots are at least whole hours apart, so 07:00, 15:00, 17:00 and 21:00 here are
 * empty slots (a finer grid is allowed); a slot holding a fixed-time task is not empty; whether busy time
 * and its rest offer empty slots is left open (not tested); the timeline is drawn in full, not lazily; the
 * open strip is left out when nothing is open for the day; the load bar sits at the top of the view, above
 * the list or calendar, and says its level in words to the screen reader.
 */
@OptIn(ExperimentalTestApi::class)
class TodayCalendarScreenTest {
    private val actions = RecordingTodayActions()

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
        durationMinutes: Int = 30,
    ) = TodayRow("occ-$name", "task-$name", TODAY, TODAY, time, title, 2, durationMinutes, null, Priority.NORMAL, false)

    private val dentist = row("dentist", "Tandlæge", LocalTime(16, 0), durationMinutes = 45)
    private val medicine = row("medicine", "Medicin", LocalTime(20, 0))
    private val laundry = row("laundry", "Vasketøj")
    private val dishes = row("dishes", "Opvask")

    private val school = BusyItem(LocalTime(8, 0), LocalTime(14, 0), LocalTime(15, 0), "Skole")
    private val untitled = BusyItem(LocalTime(18, 0), LocalTime(19, 0), LocalTime(19, 0), null)

    private val calendar =
        TodayCalendar(
            wakingStart = LocalTime(7, 0),
            wakingEnd = LocalTime(22, 0),
            busy = listOf(school, untitled),
            fixed = listOf(dentist, medicine),
            openStrip = listOf(laundry, dishes),
        )

    @Suppress("LongParameterList") // one parameter per part of the day the tests vary
    private fun today(
        calendarOn: Boolean = true,
        calendar: TodayCalendar? = this.calendar,
        load: LoadLevel? = null,
        showPush: Boolean = true,
        day: LocalDate = TODAY,
    ) = Today(
        now = null,
        atSetTimes = listOf(dentist, medicine),
        anyTime = listOf(laundry, dishes),
        done = emptyList(),
        earlierNotMarked = emptyList(),
        calendarOn = calendarOn,
        calendar = calendar,
        load = load,
        showPush = showPush,
        day = day,
    )

    private fun ComposeUiTest.show(state: TodayState) = setContent { TodayScreen(state, PushScreenState(), actions) }

    private fun ComposeUiTest.showCalendar(today: Today = today()) = show(TodayState(today, calendarShown = true))

    private fun SemanticsNodeInteraction.top(): Dp = getUnclippedBoundsInRoot().top

    private fun SemanticsNodeInteraction.bottom(): Dp = getUnclippedBoundsInRoot().bottom

    private fun SemanticsNodeInteraction.said(): String = shownText() + " " + screenReaderLabel()

    private val tolerance = 1.dp

    // AC-26 the switch

    @Test
    fun `AC-26 the Today view opens on the list with a switch offering Liste and Kalender`() =
        runComposeUiTest {
            show(TodayState(today()))

            assertEquals(text(Res.string.today_show_list), onNodeWithTag(TodayTags.SHOW_LIST).shownText())
            assertEquals(text(Res.string.today_show_calendar), onNodeWithTag(TodayTags.SHOW_CALENDAR).shownText())
            onNodeWithTag(TodayTags.SHOW_LIST).assertIsSelected()
            onNodeWithTag(TodayTags.SHOW_CALENDAR).assertIsNotSelected()
            onNodeWithTag(TodayTags.GROUP_AT_SET_TIMES).assertExists()
            onNodeWithTag(TodayTags.CALENDAR).assertDoesNotExist()
        }

    @Test
    fun `AC-26 the switch at the top sits above the list`() =
        runComposeUiTest {
            show(TodayState(today()))

            assertTrue(onNodeWithTag(TodayTags.SHOW_LIST).top() < onNodeWithTag(TodayTags.GROUP_AT_SET_TIMES).top())
        }

    @Test
    fun `AC-26 tapping Kalender asks for the calendar and tapping Liste for the list`() =
        runComposeUiTest {
            show(TodayState(today()))

            onNodeWithTag(TodayTags.SHOW_CALENDAR).performClick()
            onNodeWithTag(TodayTags.SHOW_LIST).performClick()

            assertEquals(listOf("calendar true", "calendar false"), actions.taps)
        }

    @Test
    fun `AC-26 with the calendar chosen the calendar shows instead of the list`() =
        runComposeUiTest {
            showCalendar()

            onNodeWithTag(TodayTags.CALENDAR).assertExists()
            onNodeWithTag(TodayTags.SHOW_CALENDAR).assertIsSelected()
            onNodeWithTag(TodayTags.SHOW_LIST).assertIsNotSelected()
            onNodeWithTag(TodayTags.GROUP_AT_SET_TIMES).assertDoesNotExist()
            onNodeWithTag(TodayTags.GROUP_ANY_TIME).assertDoesNotExist()
        }

    @Test
    fun `AC-26 with the calendar turned off in settings there is no switch and the list shows`() =
        runComposeUiTest {
            showCalendar(today(calendarOn = false))

            onNodeWithTag(TodayTags.SHOW_LIST).assertDoesNotExist()
            onNodeWithTag(TodayTags.SHOW_CALENDAR).assertDoesNotExist()
            onNodeWithTag(TodayTags.CALENDAR).assertDoesNotExist()
            onNodeWithTag(TodayTags.GROUP_AT_SET_TIMES).assertExists()
        }

    @Test
    fun `AC-26 without waking hours to draw there is no switch and the list shows`() =
        runComposeUiTest {
            showCalendar(today(calendar = null))

            onNodeWithTag(TodayTags.SHOW_CALENDAR).assertDoesNotExist()
            onNodeWithTag(TodayTags.CALENDAR).assertDoesNotExist()
            onNodeWithTag(TodayTags.GROUP_AT_SET_TIMES).assertExists()
        }

    // AC-26 the timeline

    @Test
    fun `AC-26 the timeline runs from the first to the last waking hour`() =
        runComposeUiTest {
            showCalendar()

            onNodeWithTag(TodayTags.slot(LocalTime(7, 0))).assertExists()
            onNodeWithTag(TodayTags.slot(LocalTime(21, 0))).assertExists()
            onNodeWithTag(TodayTags.slot(LocalTime(6, 0))).assertDoesNotExist()
            onNodeWithTag(TodayTags.slot(LocalTime(22, 0))).assertDoesNotExist()
            val first = onNodeWithTag(TodayTags.slot(LocalTime(7, 0)))
            assertTrue(first.top() < onNodeWithTag(TodayTags.slot(LocalTime(21, 0))).top())
        }

    @Test
    fun `AC-26 busy time shows as a block with its title and as Optaget when it has none`() =
        runComposeUiTest {
            showCalendar()

            assertTrue("Skole" in onNodeWithTag(TodayTags.busy(school.start)).said())
            assertTrue(text(Res.string.today_busy) in onNodeWithTag(TodayTags.busy(untitled.start)).said())
        }

    @Test
    fun `AC-26 a busy block sits at its time on the timeline`() =
        runComposeUiTest {
            showCalendar()

            val block = onNodeWithTag(TodayTags.busy(untitled.start))
            assertTrue(onNodeWithTag(TodayTags.slot(LocalTime(17, 0))).bottom() <= block.top() + tolerance)
            assertTrue(block.bottom() <= onNodeWithTag(TodayTags.slot(LocalTime(21, 0))).top() + tolerance)
        }

    @Test
    fun `AC-26 the rest after busy time is shaded right after the block up to the end of the rest`() =
        runComposeUiTest {
            showCalendar()

            val rest = onNodeWithTag(TodayTags.rest(school.start))
            assertTrue(onNodeWithTag(TodayTags.busy(school.start)).bottom() <= rest.top() + tolerance)
            assertTrue(rest.bottom() <= onNodeWithTag(TodayTags.slot(LocalTime(15, 0))).top() + tolerance)
        }

    @Test
    fun `AC-26 busy time without rest has no shaded rest`() =
        runComposeUiTest {
            showCalendar()

            onNodeWithTag(TodayTags.rest(untitled.start)).assertDoesNotExist()
        }

    @Test
    fun `AC-26 a fixed-time task sits at its time on the timeline with its title and time`() =
        runComposeUiTest {
            showCalendar()

            val task = onNodeWithTag(TodayTags.calendarTask(dentist.occurrenceId))
            val said = task.said()
            assertTrue("Tandlæge" in said && "16:00" in said, said)
            assertTrue(onNodeWithTag(TodayTags.slot(LocalTime(15, 0))).bottom() <= task.top() + tolerance)
            assertTrue(task.bottom() <= onNodeWithTag(TodayTags.slot(LocalTime(17, 0))).top() + tolerance)
            assertTrue(task.top() < onNodeWithTag(TodayTags.calendarTask(medicine.occurrenceId)).top())
        }

    @Test
    fun `AC-26 tasks open for the day sit in a strip at the top of the calendar`() =
        runComposeUiTest {
            showCalendar()

            val strip = onNodeWithTag(TodayTags.OPEN_STRIP)
            val said = strip.said()
            assertTrue("Vasketøj" in said && "Opvask" in said, said)
            assertTrue(strip.bottom() <= onNodeWithTag(TodayTags.slot(LocalTime(7, 0))).top() + tolerance)
        }

    @Test
    fun `AC-26 with nothing open for the day there is no strip`() =
        runComposeUiTest {
            showCalendar(today(calendar = calendar.copy(openStrip = emptyList())))

            onNodeWithTag(TodayTags.OPEN_STRIP).assertDoesNotExist()
        }

    // AC-26 tap an empty slot to add

    @Test
    fun `AC-26 tapping an empty slot adds a task on that day at that time`() =
        runComposeUiTest {
            showCalendar()

            onNodeWithTag(TodayTags.slot(LocalTime(17, 0))).performScrollTo().performClick()

            assertEquals(listOf("add 2026-12-15 17:00"), actions.taps)
        }

    @Test
    fun `AC-26 tapping the first waking hour adds a task at that hour`() =
        runComposeUiTest {
            showCalendar()

            onNodeWithTag(TodayTags.slot(LocalTime(7, 0))).performScrollTo().performClick()

            assertEquals(listOf("add 2026-12-15 07:00"), actions.taps)
        }

    @Test
    fun `AC-26 on a day opened from the Week view a tapped slot adds on that day`() =
        runComposeUiTest {
            showCalendar(today(day = LocalDate(2026, 12, 17), showPush = false))

            onNodeWithTag(TodayTags.slot(LocalTime(21, 0))).performScrollTo().performClick()

            assertEquals(listOf("add 2026-12-17 21:00"), actions.taps)
        }

    @Test
    fun `AC-26 an empty slot tells a screen reader it adds a task at its time`() =
        runComposeUiTest {
            showCalendar()

            val label = runBlocking { getString(Res.string.today_add_at, "17:00") }
            assertEquals(label, onNodeWithTag(TodayTags.slot(LocalTime(17, 0))).screenReaderLabel())
        }

    @Test
    fun `AC-26 the time of a fixed-time task is not an empty slot`() =
        runComposeUiTest {
            showCalendar()

            onNodeWithTag(TodayTags.slot(LocalTime(16, 0))).assertDoesNotExist()
            onNodeWithTag(TodayTags.slot(LocalTime(20, 0))).assertDoesNotExist()
        }

    // AC-28 push at the bottom of the calendar

    @Test
    fun `AC-28 Push the rest of today sits at the bottom of the calendar and opens the push screen`() =
        runComposeUiTest {
            showCalendar()

            val push = onNodeWithTag(TodayTags.PUSH)
            assertEquals(text(Res.string.today_push), push.shownText())
            assertTrue(onNodeWithTag(TodayTags.slot(LocalTime(21, 0))).bottom() <= push.top() + tolerance)
            push.performScrollTo().performClick()
            assertEquals(listOf("open push"), actions.taps)
        }

    @Test
    fun `AC-28 Push the rest of today is hidden on the calendar when nothing left today can move`() =
        runComposeUiTest {
            showCalendar(today(showPush = false))

            onNodeWithTag(TodayTags.CALENDAR).assertExists()
            onNodeWithTag(TodayTags.PUSH).assertDoesNotExist()
        }

    // AC-27 the load bar

    @Test
    fun `AC-27 with Day load on the bar says room left, full or over`() {
        val words =
            mapOf(
                LoadLevel.ROOM_LEFT to Res.string.load_room_left,
                LoadLevel.FULL to Res.string.load_full,
                LoadLevel.OVER to Res.string.load_over,
            )
        words.forEach { (level, word) ->
            runComposeUiTest {
                show(TodayState(today(load = level)))

                val said = onNodeWithTag(TodayTags.LOAD).said()
                assertTrue(text(word) in said, "$level: $said")
            }
        }
    }

    @Test
    fun `AC-27 the load bar sits at the top above the list`() =
        runComposeUiTest {
            show(TodayState(today(load = LoadLevel.FULL)))

            assertTrue(onNodeWithTag(TodayTags.LOAD).bottom() <= onNodeWithTag(TodayTags.GROUP_AT_SET_TIMES).top())
        }

    @Test
    fun `AC-27 the load bar also shows above the calendar`() =
        runComposeUiTest {
            showCalendar(today(load = LoadLevel.OVER))

            val bar = onNodeWithTag(TodayTags.LOAD)
            assertTrue(text(Res.string.load_over) in bar.said())
            assertTrue(bar.bottom() <= onNodeWithTag(TodayTags.CALENDAR).top())
        }

    @Test
    fun `AC-27 there is no load bar while the Day load detail is off`() {
        runComposeUiTest {
            show(TodayState(today(load = null)))

            onNodeWithTag(TodayTags.LOAD).assertDoesNotExist()
        }
        runComposeUiTest {
            showCalendar(today(load = null))

            onNodeWithTag(TodayTags.LOAD).assertDoesNotExist()
        }
    }
}
