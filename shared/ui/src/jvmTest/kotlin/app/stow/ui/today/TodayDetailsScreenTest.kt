package app.stow.ui.today

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.TodayDetailsDto
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.client.views.MovedMark
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.moved_mark
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.next_energy
import app.stow.ui.resources.priority_mark_high
import app.stow.ui.resources.today_done
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * T-27 part 2: the Today list shows only the details that are on (spec 003 AC-35; Views "Detail settings":
 * Today has Time, Anchor icon, Done count and Busy time on, Energy, Priority mark, Day load, Moved mark and Task
 * note off). Day load is pinned by [TodayCalendarScreenTest] and busy time on the calendar in `shared/client`
 * (`DetailSwitchesTest`). Compose UI tests on the JVM target (CI only).
 *
 * The day: the dentist at 15:20 (Now), medicine at 20:00 (Anchored, High, with a note), laundry any time, and
 * four tasks done.
 *
 * API added (names chosen here):
 * - `Today.details: TodayDetailsDto` (`shared/client`, see `DetailSwitchesTest`): the screen reads the switches
 *   from it.
 * - `TodayState.marks: Map<String, MovedMark> = emptyMap()`: the moved marks from
 *   `Moves.marks(plan, AppViewDto.TODAY)`, keyed by occurrence id (see [MovedMarksFlowTest]).
 * - `TodayTags.priority(occurrenceId)` (the priority mark in a row) and `TodayTags.movedMark(occurrenceId)` (the
 *   moved mark in a row, with the screen reader label `moved_mark`, "Flyttet af Stow").
 * - Danish string `priority_mark_high` ("Høj prioritet"), as in the Next view; energy reads as `next_energy`
 *   ("%1$d energipoint"), as in the Next view.
 *
 * Readings chosen: with Done count off the Done group keeps its heading (so it can still be unfolded) but shows
 * no count; the priority mark shows on a High task and not on a Normal one (Low left open). What Busy time
 * means in the list (as opposed to the calendar) is left open; see the T-27 report.
 */
@OptIn(ExperimentalTestApi::class)
class TodayDetailsScreenTest {
    private val recorder = RecordingTodayActions()

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", TODAY, TODAY, time, title, 2, 30, null, Priority.NORMAL, false)

    private val dentist = row("dentist", "Tandlæge", LocalTime(15, 20))
    private val medicine =
        row("medicine", "Medicin", LocalTime(20, 0))
            .copy(energy = 3, note = "Tag den med vand", priority = Priority.HIGH, anchored = true)
    private val laundry = row("laundry", "Vasketøj")
    private val doneRows = (1..4).map { row("done$it", "Færdig $it") }

    private val mark =
        MovedMark(
            moveId = 7,
            fromDate = TODAY.minus(1, DateTimeUnit.DAY),
            fromTime = null,
            why = MoveWhy(MoveReasonKey.AUTOMATIC),
            undo = Action.UndoMoves("", listOf(7L)),
        )

    private fun today(details: TodayDetailsDto) =
        Today(
            now = dentist,
            atSetTimes = listOf(medicine),
            anyTime = listOf(laundry),
            done = doneRows,
            earlierNotMarked = emptyList(),
            calendarOn = true,
            calendar = null,
            load = null,
            showPush = false,
            day = TODAY,
            details = details,
        )

    private fun ComposeUiTest.show(
        details: TodayDetailsDto = TodayDetailsDto(),
        marks: Map<String, MovedMark> = emptyMap(),
    ) = setContent { TodayScreen(TodayState(today(details), marks = marks), PushScreenState(), recorder) }

    /** The nodes matching [matcher] inside the row of occurrence [occurrenceId]. */
    private fun ComposeUiTest.countInRow(
        occurrenceId: String,
        matcher: SemanticsMatcher,
    ): Int {
        val inRow = hasAnyAncestor(hasTestTag(TodayTags.row(occurrenceId)))
        return onAllNodes(matcher and inRow, useUnmergedTree = true).fetchSemanticsNodes().size
    }

    private fun ComposeUiTest.tagCount(tag: String): Int {
        val nodes = onAllNodes(hasTestTag(tag), useUnmergedTree = true)
        return nodes.fetchSemanticsNodes().size
    }

    private val anchoredLabel get() = hasContentDescription(text(Res.string.next_anchored))

    // Time of the task (default on)

    @Test
    fun `AC-35 Today shows each task's time while the Time detail is on as by default`() =
        runComposeUiTest {
            show()

            assertEquals(1, countInRow("occ-dentist", hasText("15:20", substring = true)))
            assertEquals(1, countInRow("occ-medicine", hasText("20:00", substring = true)))
        }

    @Test
    fun `AC-35 Today leaves the times out while the Time detail is off`() =
        runComposeUiTest {
            show(TodayDetailsDto(time = false))

            assertEquals(1, countInRow("occ-medicine", hasText("Medicin", substring = true)))
            assertEquals(0, countInRow("occ-dentist", hasText("15:20", substring = true)))
            assertEquals(0, countInRow("occ-medicine", hasText("20:00", substring = true)))
        }

    // Anchor icon (default on)

    @Test
    fun `AC-35 Today shows the anchor icon on an Anchored task while the detail is on as by default`() =
        runComposeUiTest {
            show()

            assertEquals(1, countInRow("occ-medicine", anchoredLabel))
            assertEquals(0, countInRow("occ-laundry", anchoredLabel))
        }

    @Test
    fun `AC-35 Today leaves the anchor icon out while the Anchor icon detail is off`() =
        runComposeUiTest {
            show(TodayDetailsDto(anchorIcon = false))

            onNodeWithTag(TodayTags.row("occ-medicine")).assertExists()
            assertEquals(0, countInRow("occ-medicine", anchoredLabel))
        }

    // Energy per task (default off)

    @Test
    fun `AC-35 Today leaves energy out while the Energy detail is off as by default`() =
        runComposeUiTest {
            show()

            val energy = runBlocking { getString(Res.string.next_energy, 3) }
            onNodeWithTag(TodayTags.row("occ-medicine")).assertExists()
            assertEquals(0, countInRow("occ-medicine", hasText(energy, substring = true)))
        }

    @Test
    fun `AC-35 Today shows each task's energy while the Energy detail is on`() =
        runComposeUiTest {
            show(TodayDetailsDto(energy = true))

            val three = runBlocking { getString(Res.string.next_energy, 3) }
            val two = runBlocking { getString(Res.string.next_energy, 2) }
            assertEquals(1, countInRow("occ-medicine", hasText(three, substring = true)))
            assertEquals(1, countInRow("occ-laundry", hasText(two, substring = true)))
        }

    // Priority mark (default off)

    @Test
    fun `AC-35 Today leaves the priority mark out while the Priority mark detail is off as by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.row("occ-medicine")).assertExists()
            assertEquals(0, tagCount(TodayTags.priority("occ-medicine")))
        }

    @Test
    fun `AC-35 Today marks a High priority task while the Priority mark detail is on`() =
        runComposeUiTest {
            show(TodayDetailsDto(priorityMark = true))

            val markNode = onNodeWithTag(TodayTags.priority("occ-medicine"), useUnmergedTree = true)
            assertEquals(text(Res.string.priority_mark_high), markNode.screenReaderLabel())
        }

    @Test
    fun `AC-35 Today puts no priority mark on a Normal priority task`() =
        runComposeUiTest {
            show(TodayDetailsDto(priorityMark = true))

            onNodeWithTag(TodayTags.row("occ-laundry")).assertExists()
            assertEquals(0, tagCount(TodayTags.priority("occ-laundry")))
        }

    // Done count (default on)

    @Test
    fun `AC-35 Today shows the Done count while the Done count detail is on as by default`() =
        runComposeUiTest {
            show()

            val count = runBlocking { getPluralString(Res.plurals.today_done, 4, 4) }
            assertEquals(count, onNodeWithTag(TodayTags.GROUP_DONE).shownText())
        }

    @Test
    fun `AC-35 Today keeps the Done group but leaves its count out while the Done count detail is off`() =
        runComposeUiTest {
            show(TodayDetailsDto(doneCount = false))

            val heading = onNodeWithTag(TodayTags.GROUP_DONE).shownText()
            assertFalse("4" in heading, "the Done heading shows no count: $heading")
            onNodeWithTag(TodayTags.GROUP_DONE).performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("toggle done"), recorder.taps)
        }

    // Task note (default off)

    @Test
    fun `AC-35 Today leaves the task note out while the Task note detail is off as by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.row("occ-medicine")).assertExists()
            assertEquals(0, countInRow("occ-medicine", hasText("Tag den med vand", substring = true)))
        }

    @Test
    fun `AC-35 Today shows the task note in its row while the Task note detail is on`() =
        runComposeUiTest {
            show(TodayDetailsDto(taskNote = true))

            assertEquals(1, countInRow("occ-medicine", hasText("Tag den med vand", substring = true)))
        }

    // Moved mark (default off: Moves.marks gives none, see MovedMarksFlowTest)

    @Test
    fun `AC-35 Today shows no moved mark while it has no marks as with the Moved mark detail off`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.row("occ-laundry")).assertExists()
            assertEquals(0, tagCount(TodayTags.movedMark("occ-laundry")))
            assertEquals(0, countInRow("occ-laundry", hasContentDescription(text(Res.string.moved_mark))))
        }

    @Test
    fun `AC-35 Today shows the moved mark on a task the planner moved while the detail is on`() =
        runComposeUiTest {
            show(TodayDetailsDto(movedMark = true), marks = mapOf("occ-laundry" to mark))

            val markNode = onNodeWithTag(TodayTags.movedMark("occ-laundry"), useUnmergedTree = true)
            assertEquals(text(Res.string.moved_mark), markNode.screenReaderLabel())
            assertEquals(0, tagCount(TodayTags.movedMark("occ-medicine")))
        }
}
