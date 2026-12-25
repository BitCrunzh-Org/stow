package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stow.client.views.PostponeChoices
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextTags
import app.stow.ui.next.PostponeSheet
import app.stow.ui.next.UndoOffer
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.task_sheet_anchor
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.resources.task_sheet_history
import app.stow.ui.resources.task_sheet_make_private
import app.stow.ui.resources.task_sheet_make_shared
import app.stow.ui.resources.task_sheet_unanchor
import app.stow.ui.resources.undo
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-26 the task sheet (spec 003 AC-37, AC-39; Views "Actions on a task", "Undo") as Compose UI tests on the
 * JVM target. The sheet is stateless: it shows a `TaskSheetState` (see [TaskSheetFlowTest]) and reports taps.
 *
 * API (names chosen here), package `app.stow.ui.task`:
 * - `interface TaskSheetActions : PostponeActions { fun done(); fun postpone(); fun edit();
 *    fun ask(question: SheetQuestion); fun confirmQuestion(); fun closeQuestion(); fun history(); fun close();
 *    fun undo(); fun undoGone() }` (`PostponeActions` from `app.stow.ui.next`: the Postpone sheet's choices; the
 *    three about a question from T-40, see [TaskSheetQuestionsScreenTest]).
 * - `@Composable fun TaskSheetView(state: TaskSheetState, actions: TaskSheetActions)`: draws nothing while
 *   `state.sheet`, `state.postpone` and `state.undo` are all null; the task sheet over the view while
 *   `state.sheet` is set; the Next view's Postpone sheet (`PostponeSheetView`, `NextTags`) while
 *   `state.postpone` is set; the Undo bar (`UndoBar`, 5 seconds) while `state.undo` is set.
 * - `object TaskSheetTags`: `SHEET`, `TITLE`, `DONE`, `POSTPONE`, `EDIT`, `ANCHOR`, `UNANCHOR`, `MAKE_PRIVATE`,
 *   `MAKE_SHARED`, `HISTORY`, `DELETE`, `CLOSE`, `UNDO`.
 * - Danish strings: Done and Postpone reuse `next_done` ("Færdig") and `next_postpone` ("Udsæt"), as in Next;
 *   new `task_sheet_edit` ("Ret"), `task_sheet_anchor` ("Forankr"), `task_sheet_unanchor` ("Fjern
 *   forankring"), `task_sheet_make_private` ("Gør privat"), `task_sheet_make_shared` ("Gør delt"),
 *   `task_sheet_history` ("Historik"), `task_sheet_delete` ("Slet"), `task_sheet_close` ("Luk", the close
 *   control's words or screen reader label); the Undo bar reuses `undo` ("Fortryd").
 *
 * Readings chosen: the sheet shows the task's title as its heading; only one of Anchor or Unanchor shows, and
 * only one of Make private or Make shared; Delete sits below every other action.
 */
@OptIn(ExperimentalTestApi::class)
class TaskSheetScreenTest {
    private val actions = RecordingTaskSheetActions()
    private val taps: List<String> get() = actions.taps

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private val laundry =
        TodayRow("occ-laundry", "task-laundry", TODAY, TODAY, null, "Vasketøj", 2, 30, null, Priority.NORMAL, false)
    private val medicine =
        TodayRow(
            "occ-medicine",
            "task-medicine",
            TODAY,
            TODAY,
            LocalTime(20, 0),
            "Medicin",
            1,
            5,
            null,
            Priority.HIGH,
            true,
        )

    private val sharedSheet = TaskSheetState(sheet = TaskSheet(laundry, anchored = false, private = false))
    private val anchoredPrivateSheet = TaskSheetState(sheet = TaskSheet(medicine, anchored = true, private = true))

    private fun ComposeUiTest.show(state: TaskSheetState = sharedSheet) = setContent { TaskSheetView(state, actions) }

    private fun SemanticsNodeInteraction.top(): Dp = getUnclippedBoundsInRoot().top

    private fun SemanticsNodeInteraction.bottom(): Dp = getUnclippedBoundsInRoot().bottom

    @Test
    fun `AC-37 no sheet shows while no task is tapped`() =
        runComposeUiTest {
            show(TaskSheetState())

            onNodeWithTag(TaskSheetTags.SHEET).assertDoesNotExist()
            onNodeWithTag(TaskSheetTags.UNDO).assertDoesNotExist()
        }

    @Test
    fun `AC-37 the sheet names the tapped task`() =
        runComposeUiTest {
            show()

            assertTrue("Vasketøj" in onNodeWithTag(TaskSheetTags.TITLE).shownText())
        }

    @Test
    fun `AC-37 the sheet has Done and Postpone with the words of the Next view`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.next_done), onNodeWithTag(TaskSheetTags.DONE).shownText())
            assertEquals(text(Res.string.next_postpone), onNodeWithTag(TaskSheetTags.POSTPONE).shownText())
        }

    @Test
    fun `AC-37 the sheet has Edit History and Delete`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.task_sheet_edit), onNodeWithTag(TaskSheetTags.EDIT).shownText())
            assertEquals(text(Res.string.task_sheet_history), onNodeWithTag(TaskSheetTags.HISTORY).shownText())
            assertEquals(text(Res.string.task_sheet_delete), onNodeWithTag(TaskSheetTags.DELETE).shownText())
        }

    @Test
    fun `AC-37 a task that is not Anchored offers Anchor and not Unanchor`() =
        runComposeUiTest {
            show(sharedSheet)

            assertEquals(text(Res.string.task_sheet_anchor), onNodeWithTag(TaskSheetTags.ANCHOR).shownText())
            onNodeWithTag(TaskSheetTags.UNANCHOR).assertDoesNotExist()
        }

    @Test
    fun `AC-37 an Anchored task offers Unanchor and not Anchor`() =
        runComposeUiTest {
            show(anchoredPrivateSheet)

            assertEquals(text(Res.string.task_sheet_unanchor), onNodeWithTag(TaskSheetTags.UNANCHOR).shownText())
            onNodeWithTag(TaskSheetTags.ANCHOR).assertDoesNotExist()
        }

    @Test
    fun `AC-37 a shared task offers Make private and not Make shared`() =
        runComposeUiTest {
            show(sharedSheet)

            val words = text(Res.string.task_sheet_make_private)
            assertEquals(words, onNodeWithTag(TaskSheetTags.MAKE_PRIVATE).shownText())
            onNodeWithTag(TaskSheetTags.MAKE_SHARED).assertDoesNotExist()
        }

    @Test
    fun `AC-37 a Private task offers Make shared and not Make private`() =
        runComposeUiTest {
            show(anchoredPrivateSheet)

            val words = text(Res.string.task_sheet_make_shared)
            assertEquals(words, onNodeWithTag(TaskSheetTags.MAKE_SHARED).shownText())
            onNodeWithTag(TaskSheetTags.MAKE_PRIVATE).assertDoesNotExist()
        }

    @Test
    fun `AC-37 Delete is at the bottom below every other action`() =
        runComposeUiTest {
            show()

            val delete = onNodeWithTag(TaskSheetTags.DELETE).top()
            val others =
                listOf(
                    TaskSheetTags.DONE,
                    TaskSheetTags.POSTPONE,
                    TaskSheetTags.EDIT,
                    TaskSheetTags.ANCHOR,
                    TaskSheetTags.MAKE_PRIVATE,
                    TaskSheetTags.HISTORY,
                )
            others.forEach { tag ->
                val bottom = onNodeWithTag(tag).bottom()
                assertTrue(bottom <= delete + 1.dp, "$tag ends at $bottom, below Delete at $delete")
            }
        }

    @Test
    fun `AC-37 Done and Postpone report their taps`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskSheetTags.DONE).performClick()
            onNodeWithTag(TaskSheetTags.POSTPONE).performClick()

            assertEquals(listOf("done", "postpone"), taps)
        }

    @Test
    fun `AC-37 Edit and History report their taps`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskSheetTags.EDIT).performClick()
            onNodeWithTag(TaskSheetTags.HISTORY).performClick()

            assertEquals(listOf("edit", "history"), taps)
        }

    @Test
    fun `AC-37 Anchor and Make private ask when tapped`() =
        runComposeUiTest {
            show(sharedSheet)

            onNodeWithTag(TaskSheetTags.ANCHOR).performClick()
            onNodeWithTag(TaskSheetTags.MAKE_PRIVATE).performClick()

            assertEquals(listOf("ask ANCHOR", "ask MAKE_PRIVATE"), taps)
        }

    @Test
    fun `AC-37 Unanchor and Make shared ask when tapped`() =
        runComposeUiTest {
            show(anchoredPrivateSheet)

            onNodeWithTag(TaskSheetTags.UNANCHOR).performClick()
            onNodeWithTag(TaskSheetTags.MAKE_SHARED).performClick()

            assertEquals(listOf("ask UNANCHOR", "ask MAKE_SHARED"), taps)
        }

    @Test
    fun `AC-37 Delete asks when tapped`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskSheetTags.DELETE).performClick()

            assertEquals(listOf("ask DELETE"), taps)
        }

    @Test
    fun `AC-37 the sheet closes with a labelled close control`() =
        runComposeUiTest {
            show()

            val close = onNodeWithTag(TaskSheetTags.CLOSE)
            assertTrue(close.shownText().isNotBlank() || close.screenReaderLabel().isNotBlank())
            close.performClick()

            assertEquals(listOf("close"), taps)
        }

    @Test
    fun `AC-37 Postpone opens the Next view's Postpone sheet with its choices`() =
        runComposeUiTest {
            val choices = PostponeChoices(listOf(15, 30, 60), pickATime = true, anotherDay = null)
            show(sharedSheet.copy(sheet = null, postpone = PostponeSheet(laundry, choices)))

            onNodeWithTag(NextTags.later(30)).performClick()
            onNodeWithTag(NextTags.SKIP).performClick()

            assertEquals(listOf("later 30", "skip"), taps)
        }

    @Test
    fun `AC-39 after Done Skip or Delete the Undo bar reads Fortryd and takes it back on a tap`() =
        runComposeUiTest {
            show(TaskSheetState(undo = UndoOffer("action-1")))

            assertEquals(text(Res.string.undo), onNodeWithTag(TaskSheetTags.UNDO).shownText())
            onNodeWithTag(TaskSheetTags.UNDO).performClick()

            assertEquals(listOf("undo"), taps)
        }

    @Test
    fun `AC-39 the Undo bar goes after 5 seconds`() =
        runComposeUiTest {
            mainClock.autoAdvance = false
            show(TaskSheetState(undo = UndoOffer("action-1")))

            mainClock.advanceTimeBy(4_000)
            assertTrue("undo gone" !in taps)
            mainClock.advanceTimeBy(1_100)
            assertEquals(listOf("undo gone"), taps)
        }
}

/**
 * [TaskSheetActions] that write down every tap in [taps] as a short line, such as `done`, `later 30`,
 * `tick s2` or `answer true` (spec 006 T-5).
 */
class RecordingTaskSheetActions : TaskSheetActions {
    val taps = mutableListOf<String>()

    private fun tap(name: String) {
        taps += name
    }

    override fun done() = tap("done")

    override fun postpone() = tap("postpone")

    override fun edit() = tap("edit")

    override fun ask(question: SheetQuestion) = tap("ask $question")

    override fun confirmQuestion() = tap("confirm question")

    override fun closeQuestion() = tap("close question")

    override fun history() = tap("history")

    override fun close() = tap("close")

    override fun undo() = tap("undo")

    override fun undoGone() = tap("undo gone")

    override fun closePostpone() = tap("close postpone")

    override fun later(minutes: Int) = tap("later $minutes")

    override fun pickTime(time: LocalTime) = tap("pick $time")

    override fun anotherDay() = tap("another day")

    override fun skip() = tap("skip")

    override fun tickSubtask(subtaskId: String) = tap("tick $subtaskId")

    override fun answerDone(done: Boolean) = tap("answer $done")
}
