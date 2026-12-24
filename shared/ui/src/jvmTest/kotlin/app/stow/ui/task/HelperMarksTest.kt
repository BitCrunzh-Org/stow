package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveTargetDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.HistoryRow
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.client.views.TodayModel
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.shownText
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-19, second part (AC-41): what a helper added or moved has their name on the phone's task sheet and in
 * the move history. That the names are kept on the phone is tested in `LocalStoreHelperMarksTest` and that the history
 * has them in `MovesTest` (`shared/client`).
 *
 * API: `TaskSheet` gains, last, `val addedBy: String? = null`, which `TaskSheetFlow` takes from the task;
 * `HistoryRow` gains, last, `val movedBy: String? = null`; `TaskSheetTags` gains `ADDED_BY`, a line below the title.
 *
 * Danish strings for the owner to read: `task_sheet_added_by` ("Tilføjet af %1$s") and `history_by_helper_name`
 * ("Flyttet af %1$s"). A move by a helper whose name is not known keeps `history_by_helper` ("Flyttet af din
 * hjælper").
 *
 * Reading: the marks are only where AC-41 says. The rows of Next, Today and Week stay as they are.
 */
@OptIn(ExperimentalTestApi::class)
class HelperMarksTest {
    private val shopping = openTask("shopping", "Indkøb").copy(addedBy = "Bo")
    private val laundry = openTask("laundry", "Vasketøj")

    /** The sheet as a tap on the task's row opens it. */
    private fun sheetOf(occurrenceId: String): TaskSheetState {
        val tasks = listOf(shopping, laundry)
        val queue = FakeQueue(copyWith(tasks, tasks.map { occurrenceOf(it) })) { at(15, 0) }
        val snoozes = StoredSnoozes(SqlDelightStore(DriverFactory().createDriver()), TimeZone.of("Europe/Copenhagen"))
        val flow = TaskSheetFlow(queue.plan, { at(15, 0) }, queue::enqueue, queue::cancel, snoozes, {}, {})
        flow.open(assertNotNull(TodayModel.row(assertNotNull(queue.plan.value), occurrenceId)))
        return flow.state.value
    }

    private fun ComposeUiTest.showHistory(vararg movedBy: Pair<ActorDto, String?>) {
        val rows =
            movedBy.mapIndexed { index, (actor, name) ->
                val id = index + 1L
                val why = MoveWhy(MoveReasonKey.BY_HAND)
                val undo = Action.UndoMoves("", listOf(id))
                HistoryRow(id, TODAY, null, MoveTargetDto.Waiting, why, actor, undo, movedBy = name)
            }
        setContent { HistoryScreen(HistoryState(laundry.id, laundry.title, rows), noActions<HistoryActions>()) }
    }

    @Test
    fun `AC-41 the sheet of a task the helper added says who added it`() =
        runComposeUiTest {
            setContent { TaskSheetView(sheetOf("occ-shopping"), noActions<TaskSheetActions>()) }

            assertEquals("Tilføjet af Bo", onNodeWithTag(TaskSheetTags.ADDED_BY).shownText())
        }

    @Test
    fun `AC-41 the sheet of the user's own task says nothing about who added it`() =
        runComposeUiTest {
            setContent { TaskSheetView(sheetOf("occ-laundry"), noActions<TaskSheetActions>()) }

            onNodeWithTag(TaskSheetTags.TITLE).assertExists()
            onNodeWithTag(TaskSheetTags.ADDED_BY).assertDoesNotExist()
        }

    @Test
    fun `AC-41 the history names the helper who moved a task and says only that when the name is not known`() =
        runComposeUiTest {
            showHistory(ActorDto.HELPER to "Bo", ActorDto.HELPER to null, ActorDto.USER to null)

            val said = listOf<Long>(1, 2, 3).map { onNodeWithTag(HistoryTags.row(it)).shownText() }

            val expected = listOf("Flyttet af Bo", "Flyttet af din hjælper", "Flyttet af dig")
            assertTrue(said.zip(expected).all { (row, words) -> row.endsWith(words) }, "$said")
        }
}
