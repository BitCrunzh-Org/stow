package app.stow.ui.helper

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_send_gone
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.helper_will_be_skipped
import org.jetbrains.compose.resources.StringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-30, second part (AC-48, with AC-34 and AC-44): Skip, Delete and Undo of a move ask before anything is
 * done, and Done does not. Where the buttons are is in [HelperTaskButtonsScreenTest]; that a delete is sent, and what
 * is said when it was not done, is in [HelperTaskFormScreenTest].
 *
 * API: [HelperTags] gains `SKIP_DIALOG`, `SKIP_CONFIRM`, `SKIP_CANCEL`, `UNDO_MOVE_DIALOG`, `UNDO_MOVE_CONFIRM` and
 * `UNDO_MOVE_CANCEL`.
 *
 * New Danish strings for the owner to read: `helper_skip_question` ("Vil du springe %1$s over?"), `helper_skip_yes`
 * ("Ja, spring over"), `helper_undo_move_question` ("Vil du fortryde flytningen af %1$s?"), `helper_undo_move_yes`
 * ("Ja, fortryd") and `helper_question_back` ("Nej, gå tilbage"), the way back in both.
 *
 * Readings, as the sheet for a move does it:
 * - A question stays open when its task goes or the helper may no longer do it. The answer is then not sent, and what
 *   is wrong is said.
 * - It closes when there is no plan any more, and does not come back with the plan.
 */
@OptIn(ExperimentalTestApi::class)
class HelperTaskQuestionsScreenTest {
    private val plan = HelperScreenFixtures.plan

    /** A [button] of the opened task that asks [question] in a [dialog] before it does anything. */
    private class Asking(
        val button: String,
        val dialog: String,
        val confirm: String,
        val cancel: String,
        val question: String,
        val answers: Pair<String, String>,
    )

    private val skip =
        Asking(
            HelperTags.TASK_SKIP,
            HelperTags.SKIP_DIALOG,
            HelperTags.SKIP_CONFIRM,
            HelperTags.SKIP_CANCEL,
            "Vil du springe Ryd op over?",
            "Ja, spring over" to "Nej, gå tilbage",
        )
    private val undoMove =
        Asking(
            HelperTags.undoMove(2),
            HelperTags.UNDO_MOVE_DIALOG,
            HelperTags.UNDO_MOVE_CONFIRM,
            HelperTags.UNDO_MOVE_CANCEL,
            "Vil du fortryde flytningen af Ryd op?",
            "Ja, fortryd" to "Nej, gå tilbage",
        )
    private val delete =
        Asking(
            HelperTags.TASK_DELETE,
            HelperTags.DELETE_DIALOG,
            HelperTags.DELETE_CONFIRM,
            HelperTags.DELETE_CANCEL,
            "Vil du slette Ryd op?",
            "Ja, slet den" to "Nej, behold den",
        )

    private fun onTidy(test: ComposeUiTest.(HelperPage) -> Unit) =
        listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
            runComposeUiTest {
                val page = HelperPage(this, size).open(HelperArea.PLAN)
                choose(HelperTags.task(tidy.id, TODAY))
                test(page)
            }
        }

    /** Runs [test] for each of the buttons that ask, with its question open. */
    private fun onEachQuestion(
        asking: List<Asking> = listOf(skip, undoMove, delete),
        test: ComposeUiTest.(HelperPage, Asking) -> Unit,
    ) = asking.forEach { each ->
        onTidy { page ->
            choose(each.button)
            assertTrue(isShown(each.dialog), "${each.button} did not ask")
            test(page, each)
        }
    }

    private fun ComposeUiTest.press(
        tag: String,
        key: Key,
    ) {
        onNodeWithTag(tag).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.pass(seconds: Int) {
        mainClock.advanceTimeBy(seconds * 1_000L)
        waitForIdle()
    }

    /** Nothing is sent, and no mark is held to be sent later. */
    private fun ComposeUiTest.assertNothingDone(
        page: HelperPage,
        why: String,
    ) {
        assertFalse(isShown(HelperTags.MARK_NOTE), "$why: a mark is held")
        assertEquals(emptyList(), page.sent, why)
    }

    private fun ComposeUiTest.assertProblem(expected: StringResource) {
        assertEquals(words(expected), says(HelperTags.SEND_PROBLEM).trim())
    }

    @Test
    fun `AC-43 AC-48 Skip Delete and Undo of a move ask first and name the task`() =
        onEachQuestion { page, asking ->
            assertTrue(asking.question in says(asking.dialog), says(asking.dialog))
            assertEquals(asking.answers, says(asking.confirm).trim() to says(asking.cancel).trim())
            if (asking == skip) pass(seconds = 6)
            assertNothingDone(page, asking.dialog)
            assertTrue(isShown(asking.dialog), "it waits for an answer")
        }

    @Test
    fun `AC-44 AC-48 the way back has the focus so a second Enter does nothing to the task`() =
        listOf(skip, undoMove, delete).forEach { asking ->
            onTidy { page ->
                onNodeWithTag(asking.button).performScrollTo().requestFocus()
                press(asking.button, Key.Enter)
                onNodeWithTag(asking.cancel).assertIsFocused()

                press(asking.cancel, Key.Enter)
                assertFalse(isShown(asking.dialog))
                onNodeWithTag(asking.button).assertIsFocused()
                assertNothingDone(page, asking.dialog)
            }
        }

    @Test
    fun `AC-44 AC-48 the way back Escape and a press beside the question all lead back to the button`() {
        val waysBack =
            mapOf<String, ComposeUiTest.(Asking) -> Unit>(
                "the way back" to { choose(it.cancel) },
                "Escape" to { press(it.dialog, Key.Escape) },
                "a press beside it" to {
                    onNodeWithTag(HelperPage.PAGE).performTouchInput { click(Offset(BESIDE, BESIDE)) }
                    waitForIdle()
                },
            )
        onEachQuestion { page, asking ->
            waysBack.entries.forEachIndexed { index, (name, goBack) ->
                if (index > 0) choose(asking.button)
                onNodeWithTag(asking.cancel).assertIsFocused()
                goBack(asking)
                val why = "${asking.dialog}, $name"
                assertFalse(isShown(asking.dialog), why)
                assertTrue(isShown(HelperTags.DETAILS), "$why: the task closed too")
                onNodeWithTag(asking.button).assertIsFocused()
                assertNothingDone(page, why)
            }
        }
    }

    @Test
    fun `AC-34 AC-48 a confirmed Skip is held with its short Undo and then sent once`() =
        onEachQuestion(listOf(skip)) { page, asking ->
            choose(asking.confirm)
            assertFalse(isShown(asking.dialog) || isShown(HelperTags.DETAILS))
            assertTrue(words(Res.string.helper_will_be_skipped, tidy.title) in says(HelperTags.MARK_NOTE))
            choose(HelperTags.MARK_UNDO)
            pass(seconds = 6)
            assertNothingDone(page, "taken back")

            choose(HelperTags.task(tidy.id, TODAY))
            choose(asking.button)
            choose(asking.confirm)
            assertEquals(emptyList(), page.sent)
            pass(seconds = 6)
            assertEquals(listOf(listOf<Action>(Action.MarkSkipped("", tidy.id, TODAY))), page.sent)
        }

    @Test
    fun `AC-48 a confirmed Undo of a move is sent and a refusal is said in the opened task`() =
        onEachQuestion(listOf(undoMove)) { page, asking ->
            page.answer = { HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) }
            choose(asking.confirm)
            assertFalse(isShown(asking.dialog))
            assertTrue(isShown(HelperTags.DETAILS))
            assertEquals(listOf(listOf<Action>(Action.UndoMoves("", listOf(2)))), page.sent)
            assertProblem(Res.string.helper_send_refused)
        }

    @Test
    fun `AC-34 AC-48 Done does not ask`() =
        onTidy { page ->
            choose(HelperTags.TASK_DONE)
            assertTrue(isShown(HelperTags.MARK_NOTE))
            assertFalse(isShown(HelperTags.DETAILS))
            pass(seconds = 6)
            assertEquals(listOf(listOf<Action>(Action.MarkDone("", tidy.id, TODAY))), page.sent)
        }

    // ---- The plan changes while a question is open --------------------------------

    private val gone =
        shown(plan.copy(tasks = plan.tasks - tidy, occurrences = plan.occurrences.filter { it.taskId != tidy.id }))

    private val notAllowed =
        PermissionPreset.SEE_ONLY.permissions.sorted().let { permissions ->
            val left = shown(plan.copy(permissions = permissions))
            left.copy(connection = left.connection.copy(permissions = permissions))
        }

    private val doneMeanwhile =
        shown(
            plan.copy(
                occurrences =
                    plan.occurrences.map { if (it.taskId == tidy.id) it.copy(status = OccurrenceStatus.DONE) else it },
            ),
        )

    private fun ComposeUiTest.show(
        page: HelperPage,
        state: HelperPlanState,
    ) {
        page.state = state
        waitForIdle()
    }

    private fun assertNotSent(
        asking: List<Asking>,
        left: HelperPlanState,
        problem: StringResource,
    ) = onEachQuestion(asking) { page, each ->
        show(page, left)
        assertTrue(isShown(each.dialog), "the question went by itself")
        choose(each.confirm)
        assertProblem(problem)
        assertNothingDone(page, each.dialog)
    }

    @Test
    fun `AC-34 AC-48 a confirmed question about a task that is gone sends nothing and says so`() =
        assertNotSent(listOf(skip, undoMove), gone, Res.string.helper_send_gone)

    @Test
    fun `AC-34 AC-48 a confirmed question the helper may no longer answer sends nothing and says so`() =
        assertNotSent(listOf(skip, undoMove), notAllowed, Res.string.helper_send_not_allowed)

    @Test
    fun `AC-34 AC-48 a task that was marked while the helper was asked is not skipped`() =
        assertNotSent(listOf(skip), doneMeanwhile, Res.string.helper_send_refused)

    @Test
    fun `AC-44 AC-48 the way back works also when the task or its button is gone`() =
        listOf(gone, notAllowed).forEach { left ->
            onEachQuestion { page, asking ->
                show(page, left)
                choose(asking.cancel)
                assertFalse(isShown(asking.dialog))
                assertFalse(isShown(asking.button))
                assertEquals(left == notAllowed, isShown(HelperTags.DETAILS))
                assertNothingDone(page, asking.dialog)
            }
        }

    @Test
    fun `AC-48 a question closes with the plan and does not come back with it`() =
        onEachQuestion { page, asking ->
            show(page, HelperPlanState.Paused(TUESDAY))
            assertFalse(isShown(asking.dialog))
            show(page, shown())
            assertFalse(isShown(asking.dialog))
            assertNothingDone(page, asking.dialog)
        }

    private companion object {
        /** From the corner of the page, where no sheet lies. */
        const val BESIDE = 5f
    }
}
