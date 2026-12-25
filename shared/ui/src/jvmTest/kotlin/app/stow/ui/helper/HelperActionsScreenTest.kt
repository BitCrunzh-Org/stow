package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.HelperPushTaskDto
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.helper.HelperSendResult
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures.THURSDAY
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.laundry
import app.stow.ui.helper.HelperScreenFixtures.medicine
import app.stow.ui.helper.HelperScreenFixtures.shopping
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_move_full
import app.stow.ui.resources.helper_move_full_private
import app.stow.ui.resources.helper_push_none
import app.stow.ui.resources.helper_push_private
import app.stow.ui.resources.helper_request_failed
import app.stow.ui.resources.helper_send_gone
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.helper_will_be_done
import app.stow.ui.resources.helper_will_be_skipped
import app.stow.ui.resources.push_undone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Slice 005 T-14, first part: the helper moves, marks, undoes and pushes (AC-22, AC-24, AC-31, AC-32, AC-34, AC-44),
 * at 09:00 on Monday 14 December. What is allowed and which day is full is in `HelperTaskActionsTest`, the sending in
 * `HelperActionSenderTest`, and a push through both in [HelperAppTest].
 *
 * API: `HelperFrame` gains `loadPushPreview: suspend () -> HelperPreviewResult` after `sendActions`; every action has a
 * blank id but `PushRestOfToday`. [HelperTags] gains, in the details, `TASK_MOVE`, `TASK_DONE`, `TASK_SKIP` and
 * `undoMove(id)`; `MOVE_DIALOG` with `moveDay(date)` (selectable, each of the plan's days), `MOVE_OTHER_DAY` (the date
 * picker), `MOVE_TIME`, `MOVE_FULL` (the notice), `MOVE_SUGGESTED` (chooses that day), `MOVE_CONFIRM` and
 * `MOVE_CANCEL`; `MARK_NOTE` with `MARK_UNDO` over the page; `PUSH` in today's panel, `PUSH_DIALOG`, `PUSH_CONFIRM`,
 * `PUSH_CANCEL`, and `PUSH_NOTE` with `PUSH_UNDO`. `SEND_PROBLEM` is in the sheet that sent, else on the page.
 *
 * New Danish strings for the owner to read: `helper_move_full` ("Dagen er fuld."), `helper_move_full_private` ("Dagen
 * er fuld, delvist på grund af private opgaver."), `helper_will_be_done` ("%1$s bliver markeret som udført."),
 * `helper_will_be_skipped` ("%1$s bliver sprunget over."), plural `helper_push_private` ("%1$d privat opgave flyttes
 * også." / "%1$d private opgaver flyttes også.") and `helper_push_none` ("Der er ingen opgaver at flytte i dag.").
 *
 * Readings:
 * - The phone can take back Done and Skip only in the 5 seconds before they are sent, and the server has no action
 *   for it. So the helper's are held as long, with a note that says what will happen and "Fortryd".
 * - After a move or an undo the details stay open. The phone has no "Flyttet til … Fortryd", so there is none here.
 * - The move sheet stays open when its task is gone or can no longer be moved, and says so; nothing is sent.
 * - A push that moves nothing cannot be confirmed. Its undo stays after no answer and goes when it is
 *   refused (not pinned) or the day is over.
 */
@OptIn(ExperimentalTestApi::class)
class HelperActionsScreenTest {
    private val friday = LocalDate(2026, 12, 18)
    private val plan = HelperScreenFixtures.plan
    private val all = PermissionPreset.FULL_SUPPORT.permissions + Permission.PUSH_DAY

    private fun with(
        permissions: Set<Permission> = all,
        plan: HelperPlan = this.plan,
    ) = HelperScreenFixtures.shown(plan.copy(permissions = permissions.sorted())).let {
        it.copy(connection = it.connection.copy(permissions = permissions.sorted()))
    }

    private fun onPlan(test: ComposeUiTest.(HelperPage) -> Unit) =
        listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
            runComposeUiTest { test(HelperPage(this, size, with()).open(HelperArea.PLAN)) }
        }

    private fun ComposeUiTest.open(task: HelperTaskDto) = choose(HelperTags.task(task.id, TODAY))

    private fun ComposeUiTest.startMove(to: LocalDate) {
        open(tidy)
        choose(HelperTags.TASK_MOVE)
        choose(HelperTags.moveDay(to))
    }

    private fun ComposeUiTest.assertProblem(expected: StringResource) {
        assertEquals(words(expected), says(HelperTags.SEND_PROBLEM).trim())
    }

    private fun ComposeUiTest.pass(seconds: Int) {
        mainClock.advanceTimeBy(seconds * 1_000L)
        waitForIdle()
    }

    private fun moveTidy(to: LocalDate) = listOf<Action>(Action.MoveByHand("", tidy.id, TODAY, to, null))

    @Test
    fun `AC-22 AC-32 an open task has only the buttons the helper may use and none to move an anchored one`() =
        runComposeUiTest {
            val page = HelperPage(this).open(HelperArea.PLAN)
            val buttons = listOf(HelperTags.TASK_MOVE, HelperTags.TASK_DONE, HelperTags.TASK_SKIP)

            fun shownFor(
                task: HelperTaskDto,
                permissions: Set<Permission> = all,
            ): List<String> {
                page.state = with(permissions)
                waitForIdle()
                open(task)
                val shown = (buttons + listOf(1L, 2L).map(HelperTags::undoMove)).filter { isShown(it) }
                choose(HelperTags.DETAILS_CLOSE)
                return shown
            }

            assertEquals(buttons + HelperTags.undoMove(2), shownFor(tidy))
            assertEquals(buttons.drop(1), shownFor(medicine), "it is anchored")
            assertEquals(emptyList(), shownFor(laundry), "it is done")
            val mayMove = listOf(HelperTags.TASK_MOVE, HelperTags.undoMove(2))
            assertEquals(mayMove, shownFor(tidy, PermissionPreset.CO_PLANNER.permissions))
            assertEquals(emptyList(), shownFor(tidy, PermissionPreset.SUPPORT.permissions))
        }

    @Test
    fun `AC-31 a full day is said before the move with the next day that has room and can still be chosen`() =
        onPlan { page ->
            startMove(TUESDAY)
            assertEquals(words(Res.string.helper_move_full), says(HelperTags.MOVE_FULL).trim())
            assertTrue("16/12" in says(HelperTags.MOVE_SUGGESTED))
            choose(HelperTags.moveDay(THURSDAY))
            assertEquals(words(Res.string.helper_move_full_private), says(HelperTags.MOVE_FULL).trim())

            choose(HelperTags.MOVE_SUGGESTED)
            onNodeWithTag(HelperTags.moveDay(friday)).assertIsSelected()
            assertFalse(isShown(HelperTags.MOVE_FULL))
            assertFalse(isShown(HelperTags.MOVE_TIME), "the task is open for the day")

            choose(HelperTags.moveDay(THURSDAY))
            assertEquals(emptyList(), page.sent)
            choose(HelperTags.MOVE_CONFIRM)
            assertEquals(listOf(moveTidy(THURSDAY)), page.sent)
            assertFalse(isShown(HelperTags.MOVE_DIALOG))
            assertTrue(isShown(HelperTags.DETAILS))
        }

    @Test
    fun `AC-29 AC-31 a move is sent once and what the server did not do is said in the sheet`() =
        onPlan { page ->
            startMove(friday)
            val gate = CompletableDeferred<Unit>()
            page.answer = {
                gate.await()
                HelperSendResult.NoAnswer
            }
            repeat(2) { choose(HelperTags.MOVE_CONFIRM) }
            assertEquals(1, page.sent.size)
            gate.complete(Unit)
            waitForIdle()
            assertProblem(Res.string.helper_send_no_answer)

            page.answer = { HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) }
            choose(HelperTags.MOVE_CONFIRM)
            assertProblem(Res.string.helper_send_refused)
            onNodeWithTag(HelperTags.moveDay(friday)).assertIsSelected()
        }

    @Test
    fun `AC-32 AC-44 a move from Tasks can be left with Escape and is not sent for a task that is anchored or gone`() =
        runComposeUiTest {
            val page = HelperPage(this, HelperPage.PHONE, with()).open(HelperArea.TASKS)
            choose(HelperTags.listed(tidy.id))
            choose(HelperTags.TASK_MOVE)
            onNodeWithTag(HelperTags.MOVE_DIALOG).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertFalse(isShown(HelperTags.MOVE_DIALOG))
            onNodeWithTag(HelperTags.TASK_MOVE).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertTrue(isShown(HelperTags.MOVE_DIALOG), "the focus did not come back to the button")
            choose(HelperTags.moveDay(friday))

            val others = plan.tasks - tidy
            val problems =
                mapOf(
                    others + tidy.copy(anchored = true) to Res.string.helper_send_not_allowed,
                    others to Res.string.helper_send_gone,
                )
            problems.forEach { (tasks, problem) ->
                page.state = with(plan = plan.copy(tasks = tasks))
                waitForIdle()
                choose(HelperTags.MOVE_CONFIRM)
                assertProblem(problem)
            }
            assertEquals(emptyList(), page.sent)
        }

    @Test
    fun `AC-24 a move is undone from the history and a refusal is said there`() =
        onPlan { page ->
            open(tidy)
            page.answer = { HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) }
            choose(HelperTags.undoMove(2))
            choose(HelperTags.UNDO_MOVE_CONFIRM)
            assertProblem(Res.string.helper_send_refused)

            page.answer = { HelperSendResult.Done }
            choose(HelperTags.undoMove(2))
            choose(HelperTags.UNDO_MOVE_CONFIRM)
            assertEquals(List(2) { listOf<Action>(Action.UndoMoves("", listOf(2))) }, page.sent)
            assertTrue(isShown(HelperTags.DETAILS))
            assertFalse(isShown(HelperTags.SEND_PROBLEM))
        }

    @Test
    fun `AC-34 Done and Skip can be taken back for 5 seconds and are then sent once from any area`() =
        onPlan { page ->
            open(tidy)
            choose(HelperTags.TASK_DONE)
            assertFalse(isShown(HelperTags.DETAILS))
            assertTrue(words(Res.string.helper_will_be_done, tidy.title) in says(HelperTags.MARK_NOTE))
            choose(HelperTags.MARK_UNDO)
            pass(seconds = 6)
            assertEquals(emptyList(), page.sent)

            // A second mark does not lose the first.
            page.answer = { HelperSendResult.Refused(RejectReason.TASK_NOT_FOUND) }
            open(tidy)
            choose(HelperTags.TASK_SKIP)
            choose(HelperTags.SKIP_CONFIRM)
            assertTrue(words(Res.string.helper_will_be_skipped, tidy.title) in says(HelperTags.MARK_NOTE))
            open(medicine)
            choose(HelperTags.TASK_DONE)
            choose(HelperTags.area(HelperArea.TASKS))
            pass(seconds = 6)
            val marks = listOf(Action.MarkSkipped("", tidy.id, TODAY), Action.MarkDone("", medicine.id, TODAY))
            assertEquals<List<Action>>(marks, page.sent.flatten())
            assertFalse(isShown(HelperTags.MARK_NOTE))
            assertProblem(Res.string.helper_send_gone)
        }

    private fun preview(
        moving: List<HelperTaskDto>,
        private: Int,
        staying: List<HelperTaskDto> = emptyList(),
    ): HelperPreviewResult {
        val named = { task: HelperTaskDto -> HelperPushTaskDto(task.id, TODAY, task.title, task.time) }
        return HelperPreviewResult.Preview(HelperPushPreview(moving.map(named), private, staying.map(named)))
    }

    @Test
    fun `AC-34 a push names the shared tasks counts the private ones and can be undone`() =
        onPlan { page ->
            page.preview = { preview(listOf(shopping, tidy), private = 2, staying = listOf(medicine)) }
            choose(HelperTags.PUSH)
            val said = says(HelperTags.PUSH_DIALOG)
            val private = runBlocking { getPluralString(Res.plurals.helper_push_private, 2, 2) }
            listOf(shopping.title, tidy.title, medicine.title, private).forEach { assertTrue(it in said, said) }
            assertEquals(emptyList(), page.sent)

            // The same push is tried again after no answer, but a refused one is over.
            val results = listOf(HelperSendResult.NoAnswer, HelperSendResult.Refused(RejectReason.NOT_APPLICABLE))
            results.forEach { result ->
                page.answer = { result }
                choose(HelperTags.PUSH_CONFIRM)
                assertTrue(isShown(HelperTags.SEND_PROBLEM), "$result")
            }
            page.answer = { HelperSendResult.Done }
            choose(HelperTags.PUSH_CONFIRM)
            val pushes = page.sent.map { assertIs<Action.PushRestOfToday>(it.single()) }
            val ids = pushes.map { it.clientActionId }
            assertTrue(ids.all { it.isNotBlank() } && ids[0] == ids[1] && ids[1] != ids[2], "$ids")
            assertEquals(setOf(TODAY), pushes.map { it.date }.toSet())
            assertFalse(isShown(HelperTags.PUSH_DIALOG))
            assertTrue(isShown(HelperTags.PUSH_NOTE))

            page.answer = { HelperSendResult.NoAnswer }
            choose(HelperTags.PUSH_UNDO)
            assertProblem(Res.string.helper_send_no_answer)
            page.answer = { HelperSendResult.Done }
            choose(HelperTags.PUSH_UNDO)
            assertEquals(listOf<Action>(Action.UndoMoves("", pushActionId = ids[2])), page.sent.last())
            assertFalse(isShown(HelperTags.PUSH_UNDO))
            assertTrue(words(Res.string.push_undone) in pageSays())
        }

    @Test
    fun `AC-34 a push is offered today when something moves and undone only that day`() =
        runComposeUiTest {
            val page = HelperPage(this, state = with()).open(HelperArea.PLAN)
            choose(HelperTags.day(TUESDAY))
            assertFalse(isShown(HelperTags.PUSH))
            choose(HelperTags.day(TODAY))
            val nothingToConfirm =
                mapOf(
                    HelperPreviewResult.NoAnswer to Res.string.helper_request_failed,
                    HelperPreviewResult.NoAccess to Res.string.helper_send_not_allowed,
                    preview(emptyList(), private = 0) to Res.string.helper_push_none,
                )
            nothingToConfirm.forEach { (result, expected) ->
                page.preview = { result }
                choose(HelperTags.PUSH)
                assertTrue(words(expected) in says(HelperTags.PUSH_DIALOG), "$result")
                assertFalse(isShown(HelperTags.PUSH_CONFIRM), "$result")
                choose(HelperTags.PUSH_CANCEL)
            }
            assertEquals(emptyList(), page.sent)

            page.preview = { preview(emptyList(), private = 1) }
            choose(HelperTags.PUSH)
            choose(HelperTags.PUSH_CONFIRM)
            assertTrue(isShown(HelperTags.PUSH_UNDO))
            page.now = page.now.copy(date = TUESDAY)
            page.state = with(plan = plan.copy(today = TUESDAY, days = plan.days.drop(1)))
            waitForIdle()
            assertFalse(isShown(HelperTags.PUSH_UNDO), "the day is over")

            page.state = with(PermissionPreset.FULL_SUPPORT.permissions)
            waitForIdle()
            assertFalse(isShown(HelperTags.PUSH))
        }
}
