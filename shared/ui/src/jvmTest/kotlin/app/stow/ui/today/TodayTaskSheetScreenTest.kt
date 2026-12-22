package app.stow.ui.today

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.client.views.Today
import app.stow.client.views.TodayCalendar
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_mark_done
import app.stow.ui.resources.today_skip_earlier
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-26 tapping a task in Today opens the task sheet (spec 003 AC-37), and the rows of the folded "Earlier, not
 * marked" group can be marked done or skipped (AC-40), as Compose UI tests on the JVM target. The screen is
 * stateless; the taps go to `TodayActions` (see [RecordingTodayActions]).
 *
 * Today is Tuesday 15 December 2026; gym ("Træning") was left Planned yesterday and is in the group.
 *
 * API (names chosen here), package `app.stow.ui.today`:
 * - `TodayActions` gains `fun openTask(row: TodayRow)` (a tap on a task in the list, on the calendar's
 *   timeline, or on a day opened from the Week view: the app opens the task sheet) and
 *   `fun skipEarlier(row: TodayRow)` (Skip on a row of "Earlier, not marked").
 * - A row of "Earlier, not marked" has the same round tick as an open row (`TodayTags.tick`, labelled with
 *   `today_mark_done`, reporting `tick(row)`) and a Skip button `TodayTags.skip(occurrenceId)` with the new
 *   string `today_skip_earlier` ("Spring over"), reporting `skipEarlier(row)`.
 *
 * Readings chosen: the whole row of a task (not its tick) opens the sheet; the task in the calendar's open
 * strip is not pinned here, since the strip reads as one item (T-22).
 */
@OptIn(ExperimentalTestApi::class)
class TodayTaskSheetScreenTest {
    private val actions = RecordingTodayActions()
    private val taps: List<String> get() = actions.taps

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", TODAY, TODAY, time, title, 2, 30, null, Priority.NORMAL, false)

    private val dentist = row("dentist", "Tandlæge", LocalTime(15, 20))
    private val medicine = row("medicine", "Medicin", LocalTime(20, 0))
    private val laundry = row("laundry", "Vasketøj")
    private val yesterday = TODAY.minus(1, DateTimeUnit.DAY)
    private val gym = row("gym", "Træning").copy(date = yesterday, repeatDate = yesterday)

    private val calendar =
        TodayCalendar(
            wakingStart = LocalTime(7, 0),
            wakingEnd = LocalTime(22, 0),
            busy = emptyList(),
            fixed = listOf(dentist, medicine),
            openStrip = listOf(laundry),
        )

    private val today =
        Today(
            withTime = listOf(dentist, medicine),
            anyTime = listOf(laundry),
            done = emptyList(),
            earlierNotMarked = listOf(gym),
            calendarOn = true,
            calendar = calendar,
            load = null,
            showPush = false,
            day = TODAY,
        )

    private fun ComposeUiTest.show(state: TodayState) = setContent { TodayScreen(state, PushScreenState(), actions) }

    @Test
    fun `AC-37 tapping the task happening now opens the task sheet for it`() =
        runComposeUiTest {
            show(TodayState(today))

            onNodeWithTag(TodayTags.row(dentist.occurrenceId)).performScrollTo().performClick()

            assertEquals(listOf("open task occ-dentist"), taps)
        }

    @Test
    fun `AC-37 tapping a later task with a time opens the task sheet for it`() =
        runComposeUiTest {
            show(TodayState(today))

            onNodeWithTag(TodayTags.row(medicine.occurrenceId)).performScrollTo().performClick()

            assertEquals(listOf("open task occ-medicine"), taps)
        }

    @Test
    fun `AC-37 tapping a task for any time today opens the task sheet for it`() =
        runComposeUiTest {
            show(TodayState(today))

            onNodeWithTag(TodayTags.row(laundry.occurrenceId)).performScrollTo().performClick()

            assertEquals(listOf("open task occ-laundry"), taps)
        }

    @Test
    fun `AC-37 the round tick still marks the task done without opening the sheet`() =
        runComposeUiTest {
            show(TodayState(today))

            onNodeWithTag(TodayTags.tick(laundry.occurrenceId)).performClick()

            assertEquals(listOf("tick occ-laundry"), taps)
        }

    @Test
    fun `AC-37 tapping a task on the calendar opens the task sheet for it`() =
        runComposeUiTest {
            show(TodayState(today, calendarShown = true))

            onNodeWithTag(TodayTags.calendarTask(medicine.occurrenceId)).performScrollTo().performClick()

            assertEquals(listOf("open task occ-medicine"), taps)
        }

    @Test
    fun `AC-40 an earlier row has a round tick that marks it done`() =
        runComposeUiTest {
            show(TodayState(today, earlierOpen = true))

            val tick = onNodeWithTag(TodayTags.tick(gym.occurrenceId))
            val label = runBlocking { getString(Res.string.today_mark_done, "Træning") }
            assertEquals(label, tick.screenReaderLabel())
            tick.performClick()

            assertEquals(listOf("tick occ-gym"), taps)
        }

    @Test
    fun `AC-40 an earlier row has Skip which skips it`() =
        runComposeUiTest {
            show(TodayState(today, earlierOpen = true))

            val skip = onNodeWithTag(TodayTags.skip(gym.occurrenceId))
            val words = runBlocking { getString(Res.string.today_skip_earlier) }
            assertEquals(words, skip.shownText())
            skip.performClick()

            assertEquals(listOf("skip earlier occ-gym"), taps)
        }

    @Test
    fun `AC-40 the earlier group sits above every group of today`() =
        runComposeUiTest {
            show(TodayState(today))

            val earlier = onNodeWithTag(TodayTags.GROUP_EARLIER).getUnclippedBoundsInRoot().bottom
            listOf(dentist, medicine, laundry).forEach { row ->
                val top = onNodeWithTag(TodayTags.row(row.occurrenceId)).getUnclippedBoundsInRoot().top
                assertTrue(earlier <= top + 1.dp, "${row.title} starts at $top, above the group ending at $earlier")
            }
        }

    @Test
    fun `AC-40 the folded group shows no tick or Skip for its rows`() =
        runComposeUiTest {
            show(TodayState(today, earlierOpen = false))

            onNodeWithTag(TodayTags.tick(gym.occurrenceId)).assertDoesNotExist()
            onNodeWithTag(TodayTags.skip(gym.occurrenceId)).assertDoesNotExist()
        }

    @Test
    fun `AC-40 today's open rows have no Skip button`() =
        runComposeUiTest {
            show(TodayState(today, earlierOpen = true))

            onNodeWithTag(TodayTags.skip(laundry.occurrenceId)).assertDoesNotExist()
        }
}
