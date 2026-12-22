package app.stow.ui.today

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.TodayDetailsDto
import app.stow.client.views.BusyItem
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_busy
import app.stow.ui.resources.today_done
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-27a: Today "Busy time" in the list layout (spec 003 AC-35 as updated for OQ-18 #121): each busy block is a
 * row at its start time with its title, or "Optaget" if it has none; the row cannot be ticked or opened. Only
 * while the Today "Busy time" switch is on (on by default). Today's done count stays the number of tasks done.
 * Compose UI tests on the JVM target (CI only).
 *
 * The day: the dentist at 16:00 and medicine at 20:00 with a time, laundry any time, two tasks done; school
 * 08:00 to 14:00 without a title, football 17:00 to 18:30. Since T-27b (AC-25 changed 2026-12-22) the busy
 * rows sit in the one "Med tidspunkt" group (`TodayTags.GROUP_WITH_TIME`) by their start time.
 *
 * API added (names chosen here):
 * - `Today.busy: List<BusyItem>` (`shared/client`, see `BusyDetailsTest`), filled while the switch is on.
 * - `TodayTags.BUSY_ROW`: the tag on every busy row of the list (one node per busy block, its text merged).
 * - The untitled row reads `today_busy` ("Optaget"), as the calendar's busy block does.
 * The screen also checks `Today.details.busyTime` itself, so busy items with the switch off draw nothing.
 */
@OptIn(ExperimentalTestApi::class)
class TodayBusyRowsScreenTest {
    private val recorder = RecordingTodayActions()

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", TODAY, TODAY, time, title, 2, 30, null, Priority.NORMAL, false)

    private val dentist = row("dentist", "Tandlæge", LocalTime(16, 0))
    private val medicine = row("medicine", "Medicin", LocalTime(20, 0))
    private val laundry = row("laundry", "Vasketøj")
    private val doneRows = (1..2).map { row("done$it", "Færdig $it") }

    private val school = BusyItem(LocalTime(8, 0), LocalTime(14, 0), LocalTime(15, 0), null)
    private val football = BusyItem(LocalTime(17, 0), LocalTime(18, 30), LocalTime(18, 30), "Fodbold")

    private fun today(
        details: TodayDetailsDto = TodayDetailsDto(),
        busy: List<BusyItem> = listOf(school, football),
        withTime: List<TodayRow> = listOf(dentist, medicine),
    ): Today =
        Today(
            withTime = withTime,
            anyTime = listOf(laundry),
            done = doneRows,
            earlierNotMarked = emptyList(),
            calendarOn = true,
            calendar = null,
            load = null,
            showPush = false,
            day = TODAY,
            details = details,
            busy = busy,
        )

    private fun ComposeUiTest.show(shown: Today = today()) {
        val state = TodayState(shown)
        setContent { TodayScreen(state, PushScreenState(), recorder) }
    }

    private val busyRow = hasTestTag(TodayTags.BUSY_ROW)

    private fun ComposeUiTest.busyRowCount(): Int = onAllNodes(busyRow).fetchSemanticsNodes().size

    /** The busy row showing [text]. */
    private fun ComposeUiTest.busyRowWith(text: String) = onNode(busyRow and hasText(text, substring = true))

    private fun ComposeUiTest.topOf(tag: String) = onNodeWithTag(tag).getUnclippedBoundsInRoot().top

    private val optaget get() = runBlocking { getString(Res.string.today_busy) }

    @Test
    fun `AC-35 Today lists each busy block as a row while Busy time is on as by default`() =
        runComposeUiTest {
            show()

            assertEquals(2, busyRowCount())
        }

    @Test
    fun `AC-35 Today shows Optaget on a busy row without a title`() =
        runComposeUiTest {
            show(today(busy = listOf(school)))

            val shown = onNode(busyRow).performScrollTo().shownText()
            assertTrue(optaget in shown, "the busy row reads \"$shown\"")
        }

    @Test
    fun `AC-35 Today shows the title on a busy row with one instead of Optaget`() =
        runComposeUiTest {
            show(today(busy = listOf(football)))

            val shown = onNode(busyRow).performScrollTo().shownText()
            assertTrue("Fodbold" in shown, "the busy row reads \"$shown\"")
            assertTrue(optaget !in shown, "the busy row reads \"$shown\"")
        }

    @Test
    fun `AC-35 Today lists no busy rows while Busy time is off`() =
        runComposeUiTest {
            show(today(details = TodayDetailsDto(busyTime = false)))

            onNodeWithTag(TodayTags.row("occ-dentist")).assertExists()
            assertEquals(0, busyRowCount())
        }

    @Test
    fun `AC-35 Today places a busy row at its start time among the tasks with a time`() =
        runComposeUiTest {
            show()

            val footballTop = busyRowWith("Fodbold").getUnclippedBoundsInRoot().top
            assertTrue(topOf(TodayTags.row("occ-dentist")) < footballTop, "football at 17:00 is below the 16:00 task")
            assertTrue(footballTop < topOf(TodayTags.row("occ-medicine")), "football at 17:00 is above the 20:00 task")
        }

    @Test
    fun `AC-35 Today places a busy row that starts before every task above them`() =
        runComposeUiTest {
            show()

            val schoolTop = busyRowWith(optaget).getUnclippedBoundsInRoot().top
            assertTrue(schoolTop < topOf(TodayTags.row("occ-dentist")), "school at 08:00 is above the 16:00 task")
        }

    @Test
    fun `AC-35 Today lists busy rows also on a day without tasks with a time`() =
        runComposeUiTest {
            show(today(withTime = emptyList()))

            assertEquals(2, busyRowCount())
        }

    @Test
    fun `AC-35 a busy row cannot be ticked or opened`() =
        runComposeUiTest {
            show()

            val inBusyRow = hasAnyAncestor(busyRow)
            val clickable: SemanticsMatcher = hasClickAction()
            assertEquals(0, onAllNodes(busyRow and clickable, useUnmergedTree = true).fetchSemanticsNodes().size)
            assertEquals(0, onAllNodes(inBusyRow and clickable, useUnmergedTree = true).fetchSemanticsNodes().size)
        }

    @Test
    fun `AC-35 tapping a busy row does nothing`() =
        runComposeUiTest {
            show()

            busyRowWith("Fodbold").performScrollTo().performClick()
            waitForIdle()

            assertEquals(emptyList(), recorder.taps)
        }

    @Test
    fun `AC-35 busy rows do not change Today's done count`() =
        runComposeUiTest {
            show()

            val twoDone = runBlocking { getPluralString(Res.plurals.today_done, 2, 2) }
            assertEquals(twoDone, onNodeWithTag(TodayTags.GROUP_DONE).performScrollTo().shownText())
        }

    @Test
    fun `AC-35 Today keeps busy rows in the Med tidspunkt group above Any time today`() =
        runComposeUiTest {
            show()

            val groupTop = topOf(TodayTags.GROUP_WITH_TIME)
            val anyTimeTop = topOf(TodayTags.GROUP_ANY_TIME)
            listOf("Fodbold", optaget).forEach { text ->
                val top = busyRowWith(text).getUnclippedBoundsInRoot().top
                assertTrue(groupTop < top, "the busy row \"$text\" is below the Med tidspunkt heading")
                assertTrue(top < anyTimeTop, "the busy row \"$text\" is above Any time today")
            }
        }

    @Test
    fun `AC-35 Today shows the Med tidspunkt heading over busy rows on a day without tasks with a time`() =
        runComposeUiTest {
            show(today(withTime = emptyList()))

            val top = busyRowWith("Fodbold").getUnclippedBoundsInRoot().top
            assertTrue(topOf(TodayTags.GROUP_WITH_TIME) < top, "the busy row is below the Med tidspunkt heading")
        }
}
