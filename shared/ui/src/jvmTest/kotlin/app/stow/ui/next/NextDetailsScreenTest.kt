package app.stow.ui.next

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.NextDetailsDto
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.client.views.MovedMark
import app.stow.client.views.Next
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.moved_mark
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.priority_mark_high
import app.stow.ui.screenReaderLabel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-27 part 2: the Next view shows only the details that are on (spec 003 AC-35; Views "Detail settings":
 * Next has Time and Anchor icon on, Energy, Priority mark, "Then:", Done count, Moved mark and Task note off).
 * Energy, "Then:" and Done count are pinned by [NextScreenTest]; these tests pin the other switches.
 * Compose UI tests on the JVM target (CI only).
 *
 * API added (names chosen here), package `app.stow.ui.next`:
 * - `NextState.marks: Map<String, MovedMark> = emptyMap()`: the moved marks from
 *   `Moves.marks(plan, AppViewDto.NEXT)` (empty while Next's Moved mark detail is off), keyed by occurrence id;
 *   the shown task carries the mark while its occurrence id is in it (see [app.stow.ui.today.MovedMarksFlowTest]).
 * - `NextTags.PRIORITY` (the priority mark), `NextTags.NOTE` (the task's note), `NextTags.MOVED_MARK` (the
 *   moved mark, with the screen reader label `moved_mark`, "Flyttet af Stow").
 * - Danish string `priority_mark_high` ("Høj prioritet"): the screen reader label of the mark on a High task.
 *
 * Readings chosen: Time off leaves the time of a fixed-time task out; whether "I dag" on a task open for the day
 * also goes is left open (not pinned). The priority mark shows on a High task and not on a Normal one; Low is
 * left open (not pinned). The note shows as its own text.
 */
@OptIn(ExperimentalTestApi::class)
class NextDetailsScreenTest {
    private val noActions =
        object : NextActions {
            override fun done() = Unit

            override fun postpone() = Unit

            override fun closePostpone() = Unit

            override fun later(minutes: Int) = Unit

            override fun pickTime(time: LocalTime) = Unit

            override fun anotherDay() = Unit

            override fun skip() = Unit

            override fun undo() = Unit

            override fun undoGone() = Unit

            override fun tickSubtask(subtaskId: String) = Unit

            override fun answerDone(done: Boolean) = Unit
        }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private val medicine =
        TodayRow(
            occurrenceId = "occ-medicine",
            taskId = "task-medicine",
            repeatDate = TODAY,
            date = TODAY,
            time = LocalTime(8, 0),
            title = "Medicin",
            energy = 2,
            durationMinutes = 30,
            note = "Tag den med vand",
            priority = Priority.HIGH,
            anchored = true,
        )

    private val plain = medicine.copy(note = null, priority = Priority.NORMAL, anchored = false)

    private val mark =
        MovedMark(
            moveId = 7,
            fromDate = TODAY.minus(1, DateTimeUnit.DAY),
            fromTime = null,
            why = MoveWhy(MoveReasonKey.AUTOMATIC),
            undo = Action.UndoMoves("", listOf(7L)),
        )

    private fun ComposeUiTest.show(
        details: NextDetailsDto = NextDetailsDto(),
        row: TodayRow = medicine,
        marks: Map<String, MovedMark> = emptyMap(),
    ) = setContent { NextScreen(NextState(next = Next(row, null, null, details), marks = marks), noActions) }

    private fun ComposeUiTest.count(matcher: SemanticsMatcher): Int {
        val nodes = onAllNodes(matcher, useUnmergedTree = true)
        return nodes.fetchSemanticsNodes().size
    }

    private fun ComposeUiTest.tagCount(tag: String): Int = count(hasTestTag(tag))

    // Time of the task (default on)

    @Test
    fun `AC-35 Next shows the task's time while the Time detail is on as by default`() =
        runComposeUiTest {
            show()

            assertEquals(1, count(hasText("08:00", substring = true)))
        }

    @Test
    fun `AC-35 Next leaves the task's time out while the Time detail is off`() =
        runComposeUiTest {
            show(NextDetailsDto(time = false))

            onNodeWithTag(NextTags.TITLE).assertExists()
            assertEquals(0, count(hasText("08:00", substring = true)))
        }

    // Anchor icon (default on)

    @Test
    fun `AC-35 Next shows the anchor icon while the Anchor icon detail is on as by default`() =
        runComposeUiTest {
            show()

            assertEquals(1, count(hasContentDescription(text(Res.string.next_anchored))))
        }

    @Test
    fun `AC-35 Next leaves the anchor icon out while the Anchor icon detail is off`() =
        runComposeUiTest {
            show(NextDetailsDto(anchorIcon = false))

            onNodeWithTag(NextTags.TITLE).assertExists()
            onNodeWithTag(NextTags.ANCHOR).assertDoesNotExist()
            assertEquals(0, count(hasContentDescription(text(Res.string.next_anchored))))
        }

    // Priority mark (default off)

    @Test
    fun `AC-35 Next leaves the priority mark out while the Priority mark detail is off as by default`() =
        runComposeUiTest {
            show()

            assertEquals(0, tagCount(NextTags.PRIORITY))
            assertEquals(0, count(hasContentDescription(text(Res.string.priority_mark_high))))
        }

    @Test
    fun `AC-35 Next marks a High priority task while the Priority mark detail is on`() =
        runComposeUiTest {
            show(NextDetailsDto(priorityMark = true))

            val label = onNodeWithTag(NextTags.PRIORITY, useUnmergedTree = true).screenReaderLabel()
            assertEquals(text(Res.string.priority_mark_high), label)
        }

    @Test
    fun `AC-35 Next puts no priority mark on a Normal priority task`() =
        runComposeUiTest {
            show(NextDetailsDto(priorityMark = true), row = plain)

            onNodeWithTag(NextTags.TITLE).assertExists()
            assertEquals(0, tagCount(NextTags.PRIORITY))
        }

    // Task note (default off)

    @Test
    fun `AC-35 Next leaves the task note out while the Task note detail is off as by default`() =
        runComposeUiTest {
            show()

            assertEquals(0, count(hasText("Tag den med vand", substring = true)))
            assertEquals(0, tagCount(NextTags.NOTE))
        }

    @Test
    fun `AC-35 Next shows the task note while the Task note detail is on`() =
        runComposeUiTest {
            show(NextDetailsDto(taskNote = true))

            assertEquals(1, count(hasText("Tag den med vand", substring = true)))
            onNodeWithTag(NextTags.NOTE, useUnmergedTree = true).assertExists()
        }

    @Test
    fun `AC-35 Next shows no note line for a task without a note`() =
        runComposeUiTest {
            show(NextDetailsDto(taskNote = true), row = plain)

            onNodeWithTag(NextTags.TITLE).assertExists()
            assertEquals(0, tagCount(NextTags.NOTE))
        }

    // Moved mark (default off: Moves.marks gives none, see MovedMarksFlowTest)

    @Test
    fun `AC-35 Next shows no moved mark while it has no marks as with the Moved mark detail off`() =
        runComposeUiTest {
            show()

            onNodeWithTag(NextTags.TITLE).assertExists()
            assertEquals(0, tagCount(NextTags.MOVED_MARK))
            assertEquals(0, count(hasContentDescription(text(Res.string.moved_mark))))
        }

    @Test
    fun `AC-35 Next shows the moved mark on a task the planner moved while the detail is on`() =
        runComposeUiTest {
            show(NextDetailsDto(movedMark = true), marks = mapOf("occ-medicine" to mark))

            val label = onNodeWithTag(NextTags.MOVED_MARK, useUnmergedTree = true).screenReaderLabel()
            assertEquals(text(Res.string.moved_mark), label)
        }

    @Test
    fun `AC-35 Next shows no moved mark when only another task was moved`() =
        runComposeUiTest {
            show(NextDetailsDto(movedMark = true), marks = mapOf("occ-other" to mark))

            onNodeWithTag(NextTags.TITLE).assertExists()
            assertEquals(0, tagCount(NextTags.MOVED_MARK))
        }
}
