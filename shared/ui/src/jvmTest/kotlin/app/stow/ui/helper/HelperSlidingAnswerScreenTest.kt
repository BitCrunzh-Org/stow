package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RejectReason
import app.stow.api.RepeatRuleDto
import app.stow.api.SmallerTaskDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HandledTaskDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.client.helper.HelperSendResult
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInAnswer.KEEP
import app.stow.domain.CheckInAnswer.LET_GO
import app.stow.domain.CheckInAnswer.SMALLER
import app.stow.domain.CheckInKind
import app.stow.domain.helper.Permission
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_keep
import app.stow.ui.resources.checkin_let_go
import app.stow.ui.resources.checkin_let_go_question
import app.stow.ui.resources.checkin_smaller
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.helper_sliding_answer_name
import app.stow.ui.resources.helper_smaller_once
import app.stow.ui.resources.task_form_title_missing
import app.stow.ui.task.TaskFormTags
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-24 (AC-39, with AC-15, AC-22, AC-23, AC-43 and AC-44): the helper answers "This one keeps sliding" in
 * Attention, on a phone and a wide page. Which rows have the question is in `HelperAttentionViewTest`, and the whole
 * way to the server in [HelperAppTest]. The helper here may answer and see, and nothing else.
 *
 * API: [HelperTags] gains
 * - `answer(row: String, answer: CheckInAnswer)`, the three buttons that belong to the row with that tag. They stand
 *   before its Handled button and not in the row
 * - `SMALLER`, the small form over the page, with `SMALLER_SAVE` and `SMALLER_CANCEL`. Its two fields have the tags of
 *   the phone's form: `TaskFormTags.TITLE`, `TaskFormTags.energy(points)` and `TaskFormTags.PROBLEM`
 * The question before a one-off task is deleted is the one there is, with `DELETE_DIALOG`, `DELETE_CONFIRM` and
 * `DELETE_CANCEL`.
 *
 * What is sent is one `Action.AnswerCheckIn` with a blank id and the question's `date`, through `sendActions`.
 *
 * Strings: the words of the user's card (`checkin_keep`, `checkin_smaller`, `checkin_let_go*`) and of the phone's form
 * (`task_form_energy*`). New Danish ones for the owner to read:
 * - `helper_sliding_answer_name` ("%1$s: %2$s"), what a screen reader says of a button: "Gør mindre: Ryd op"
 * - `helper_smaller_once` ("Det gælder kun denne gang."), in the form for a repeating task
 *
 * Readings:
 * - The buttons are only in Attention. The opened task has none, as closing it is enough to be back at them.
 * - The form opens with the title and one energy point less, never below 1, and offers no more than the task has now.
 *   Both are those of that time of the task.
 * - Let go on a repeating task is sent at once, as on the phone. It only skips this time.
 * - As for Handled, a row stays until a plan without it comes, and one answer is sent at a time. What went wrong is
 *   said in the row, or in the form or question while that is open, which keeps what was typed.
 * - The focus is back on the button when the form or question is cancelled, and goes on as after Handled when the
 *   row goes.
 */
@OptIn(ExperimentalTestApi::class)
class HelperSlidingAnswerScreenTest {
    private val fixtures = HelperScreenFixtures
    private val tidy = fixtures.tidy.copy(energy = 3)
    private val walk = fixtures.walk.copy(repeat = RepeatRuleDto.EveryNDays(7))
    private val permissions = listOf(Permission.SEE_PLAN, Permission.SEE_HISTORY, Permission.ANSWER_SLIDING)
    private val planned = fixtures.plan.occurrences.first { it.taskId == tidy.id }

    /** Both keep sliding and the helper is asked about both; the questions are from Tuesday. */
    private val plan =
        fixtures.plan.copy(
            permissions = permissions,
            tasks = listOf(tidy, walk),
            occurrences = listOf(planned, planned.copy(taskId = walk.id)),
            sliding = listOf(tidy, walk).map { HelperSlidingDto(it.id, TODAY, 3) },
            slidingQuestions = listOf(tidy, walk).map { HelperSlidingQuestionDto(it.id, TODAY, TUESDAY) },
        )

    private val tidyRow = HelperTags.attentionSliding(tidy.id, TODAY)
    private val walkRow = HelperTags.attentionSliding(walk.id, TODAY)
    private val answers =
        mapOf(
            KEEP to Res.string.checkin_keep,
            SMALLER to Res.string.checkin_smaller,
            LET_GO to Res.string.checkin_let_go,
        )

    private val connection = fixtures.connection.copy(permissions = permissions)

    private fun state(plan: HelperPlan) = shown(plan).copy(connection = connection)

    private fun onAttention(
        plan: HelperPlan = this.plan,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest { test(HelperPage(this, size, state(plan)).open()) }
    }

    private fun ComposeUiTest.show(
        page: HelperPage,
        plan: HelperPlan,
    ) {
        page.state = state(plan)
        waitForIdle()
    }

    private fun without(taskId: String) =
        plan.copy(
            sliding = plan.sliding?.filter { it.taskId != taskId },
            slidingQuestions = plan.slidingQuestions.filter { it.taskId != taskId },
        )

    private fun answered(
        taskId: String,
        answer: CheckInAnswer,
        smaller: SmallerTaskDto? = null,
    ): List<Action> = listOf(Action.AnswerCheckIn("", CheckInKind.KEEPS_SLIDING, taskId, TUESDAY, answer, smaller))

    private fun ComposeUiTest.answer(
        row: String,
        answer: CheckInAnswer,
    ) = choose(HelperTags.answer(row, answer))

    private fun ComposeUiTest.press(
        tag: String,
        key: Key,
    ) {
        onNodeWithTag(tag).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.type(title: String) {
        onNodeWithTag(TaskFormTags.TITLE).performTextReplacement(title)
        waitForIdle()
    }

    private fun ComposeUiTest.typed(): String? {
        val field = onNodeWithTag(TaskFormTags.TITLE).fetchSemanticsNode()
        return field.config.getOrNull(SemanticsProperties.EditableText)?.text
    }

    private fun ComposeUiTest.energyChoices() = (1..3).filter { isShown(TaskFormTags.energy(it)) }

    @Test
    fun `AC-39 AC-43 AC-44 a row with the question has the three answers in the words of the user's card`() =
        onAttention {
            listOf(tidyRow to tidy.title, walkRow to walk.title).forEach { (row, title) ->
                answers.forEach { (answer, words) ->
                    val button = HelperTags.answer(row, answer)
                    val config = onNodeWithTag(button).fetchSemanticsNode().config
                    val name = words(Res.string.helper_sliding_answer_name, words(words), title)
                    assertEquals(listOf(name), config.getOrNull(SemanticsProperties.ContentDescription))
                    assertTrue(words(words) in says(button))
                }
                assertTrue(isShown(HelperTags.handled(row)))
            }
        }

    @Test
    fun `AC-39 AC-22 without the question the row is as before and the buttons go and come with it`() =
        onAttention(plan.copy(slidingQuestions = emptyList())) { page ->
            val buttons = answers.keys.map { HelperTags.answer(tidyRow, it) }
            assertTrue(isShown(tidyRow) && isShown(HelperTags.handled(tidyRow)))
            assertEquals(emptyList(), buttons.filter { isShown(it) })

            show(page, plan)
            assertEquals(buttons, buttons.filter { isShown(it) })
        }

    @Test
    fun `AC-39 Keep is sent once and the row stays until the plan comes without it`() =
        onAttention { page ->
            val gate = CompletableDeferred<Unit>()
            page.answer = {
                gate.await()
                HelperSendResult.Done
            }
            repeat(2) { answer(tidyRow, KEEP) }
            assertEquals(listOf(answered(tidy.id, KEEP)), page.sent)
            assertTrue(isShown(tidyRow), "the row went before the answer")
            gate.complete(Unit)

            show(page, without(tidy.id))
            assertFalse(isShown(tidyRow))
            assertTrue(isShown(walkRow))
            assertEquals(emptyList(), page.handledSent)
        }

    @Test
    fun `AC-39 Make smaller opens with the title and a lower energy and sends only those two`() =
        onAttention { page ->
            answer(tidyRow, SMALLER)
            assertEquals(tidy.title, typed())
            assertEquals(listOf(1, 2, 3), energyChoices())
            onNodeWithTag(TaskFormTags.energy(2)).assertIsSelected()
            assertFalse(words(Res.string.helper_smaller_once) in says(HelperTags.SMALLER))
            assertFalse(isShown(TaskFormTags.MORE) || isShown(TaskFormTags.NOTE), "only the two fields")
            assertEquals(emptyList(), page.sent)

            type("Ryd bordet")
            choose(TaskFormTags.energy(1))
            choose(HelperTags.SMALLER_SAVE)

            assertEquals(listOf(answered(tidy.id, SMALLER, SmallerTaskDto("Ryd bordet", 1))), page.sent)
            assertFalse(isShown(HelperTags.SMALLER))
        }

    @Test
    fun `AC-39 for a repeating task the form says it is only this time and starts from what that time has`() {
        val own = planned.copy(taskId = walk.id, overrides = OccurrenceOverridesDto(title = "Gå til søen", energy = 1))
        onAttention(plan.copy(occurrences = listOf(planned, own))) { page ->
            answer(walkRow, SMALLER)
            assertTrue(words(Res.string.helper_smaller_once) in says(HelperTags.SMALLER))
            assertEquals("Gå til søen", typed())
            assertEquals(listOf(1), energyChoices(), "it cannot be made heavier")

            choose(HelperTags.SMALLER_SAVE)
            assertEquals(listOf(answered(walk.id, SMALLER, SmallerTaskDto("Gå til søen", 1))), page.sent)
        }
    }

    @Test
    fun `AC-39 a smaller task needs a title and what is typed is kept when it is not taken`() =
        onAttention { page ->
            answer(tidyRow, SMALLER)
            type("  ")
            choose(HelperTags.SMALLER_SAVE)
            assertEquals(words(Res.string.task_form_title_missing), says(TaskFormTags.PROBLEM).trim())
            assertEquals(emptyList(), page.sent)

            type("Ryd bordet")
            page.answer = { HelperSendResult.NoAnswer }
            choose(HelperTags.SMALLER_SAVE)
            assertEquals(words(Res.string.helper_send_no_answer), says(HelperTags.SEND_PROBLEM).trim())
            assertEquals("Ryd bordet", typed())
        }

    @Test
    fun `AC-39 Let go asks before a one-off task is deleted and not for a repeating one`() =
        onAttention { page ->
            answer(tidyRow, LET_GO)
            assertTrue(words(Res.string.checkin_let_go_question, tidy.title) in says(HelperTags.DELETE_DIALOG))
            choose(HelperTags.DELETE_CANCEL)
            assertEquals(emptyList(), page.sent)

            answer(tidyRow, LET_GO)
            choose(HelperTags.DELETE_CONFIRM)
            assertFalse(isShown(HelperTags.DELETE_DIALOG))
            answer(walkRow, LET_GO)
            assertFalse(isShown(HelperTags.DELETE_DIALOG))
            assertEquals(listOf(answered(tidy.id, LET_GO), answered(walk.id, LET_GO)), page.sent)
        }

    @Test
    fun `AC-39 an answer that came too late is told in its row`() =
        onAttention { page ->
            page.answer = { HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) }
            answer(tidyRow, KEEP)
            assertEquals(words(Res.string.helper_send_refused), says(HelperTags.SEND_PROBLEM).trim())

            show(page, without(tidy.id))
            assertFalse(isShown(HelperTags.SEND_PROBLEM))
        }

    @Test
    fun `AC-23 Handled on a row with the question answers nothing`() =
        onAttention { page ->
            choose(HelperTags.handled(tidyRow))
            assertEquals(listOf(HandledRequest(sliding = listOf(HandledTaskDto(tidy.id, TODAY)))), page.handledSent)
            assertEquals(emptyList(), page.sent)
        }

    @Test
    fun `AC-44 the answers are reached in order with the keyboard and the focus is not lost`() =
        onAttention { page ->
            val stops = listOf(tidyRow) + answers.keys.map { HelperTags.answer(tidyRow, it) }
            onNodeWithTag(tidyRow).performScrollTo().requestFocus()
            waitForIdle()
            (stops + HelperTags.handled(tidyRow) + walkRow).zipWithNext().forEach { (from, to) ->
                press(from, Key.Tab)
                onNodeWithTag(to).assertIsFocused()
            }

            mapOf(SMALLER to HelperTags.SMALLER, LET_GO to HelperTags.DELETE_DIALOG).forEach { (answer, sheet) ->
                val button = HelperTags.answer(tidyRow, answer)
                onNodeWithTag(button).performScrollTo().requestFocus()
                press(button, Key.Enter)
                assertTrue(isShown(sheet))
                press(sheet, Key.Escape)
                assertFalse(isShown(sheet))
                onNodeWithTag(button).assertIsFocused()
            }

            val keep = HelperTags.answer(tidyRow, KEEP)
            onNodeWithTag(keep).performScrollTo().requestFocus()
            press(keep, Key.Enter)
            show(page, without(tidy.id))
            onNodeWithTag(HelperTags.handled(walkRow)).assertIsFocused()
        }

    /** Opens the form of the first row with the keyboard, over a page that has both rows again. */
    private fun ComposeUiTest.openSmaller(page: HelperPage) {
        show(page, plan)
        val button = HelperTags.answer(tidyRow, SMALLER)
        onNodeWithTag(button).performScrollTo().requestFocus()
        press(button, Key.Enter)
        assertTrue(isShown(HelperTags.SMALLER))
    }

    @Test
    fun `AC-44 when the row goes while its form is open the focus is on the next row or the heading after it`() {
        val none = plan.copy(sliding = emptyList(), slidingQuestions = emptyList())
        val focusIn = mapOf(without(tidy.id) to HelperTags.handled(walkRow), none to HelperTags.HEADING)
        onAttention { page ->
            focusIn.forEach { (left, focused) ->
                listOf(HelperTags.SMALLER_SAVE, HelperTags.SMALLER_CANCEL).forEach { close ->
                    openSmaller(page)
                    show(page, left)
                    assertTrue(isShown(HelperTags.SMALLER), "the form went with its row")

                    choose(close)
                    assertFalse(isShown(HelperTags.SMALLER))
                    onNodeWithTag(focused).assertIsFocused()
                }
            }
            assertEquals(focusIn.size, page.sent.size, "only Save sends")
        }
    }

    @Test
    fun `AC-44 when only the question goes the focus is on Handled in the same row`() =
        onAttention { page ->
            val unasked = plan.copy(slidingQuestions = without(tidy.id).slidingQuestions)
            val keep = HelperTags.answer(tidyRow, KEEP)
            onNodeWithTag(keep).performScrollTo().requestFocus()
            waitForIdle()
            show(page, unasked)
            assertFalse(isShown(keep))
            onNodeWithTag(HelperTags.handled(tidyRow)).assertIsFocused()

            openSmaller(page)
            show(page, unasked)
            choose(HelperTags.SMALLER_CANCEL)
            onNodeWithTag(HelperTags.handled(tidyRow)).assertIsFocused()
        }

    @Test
    fun `AC-22 the answers fit the page also with a long title`() {
        val long = "Vask tøj, hæng det op og læg det på plads i skabet i soveværelset ".repeat(3).trim()
        onAttention(plan.copy(tasks = listOf(tidy.copy(title = long), walk))) {
            val page = onNodeWithTag(HelperTags.PAGE).fetchSemanticsNode().boundsInRoot
            answers.keys.map { HelperTags.answer(tidyRow, it) }.plus(HelperTags.handled(tidyRow)).forEach { tag ->
                val button = onNodeWithTag(tag).fetchSemanticsNode()
                val left = button.positionInRoot.x
                val fits = button.size.width > 0 && left >= page.left && left + button.size.width <= page.right
                assertTrue(fits, "$tag is outside the page")
            }
        }
    }
}
