package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures.FETCHED
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.shopping
import app.stow.ui.helper.HelperScreenFixtures.steps
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.helper.HelperScreenFixtures.withSteps
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.helper_subtasks_read_only
import app.stow.ui.resources.subtask_progress
import app.stow.ui.resources.subtask_state_done
import app.stow.ui.resources.subtask_state_not_done
import app.stow.ui.resources.task_form_subtasks
import app.stow.ui.resources.task_form_subtasks_all_times
import app.stow.ui.task.SubtaskTags
import app.stow.ui.task.TaskFormTags
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 005 T-29 (AC-47, with AC-22, AC-29, AC-30, AC-43 and AC-44): the subtasks of a task on the helper's page, at
 * 09:00 on Monday 14 December. "Ryd op" has three, and the first is ticked. What can be ticked is in
 * `HelperSubtasksViewTest`, a tick through the sender in [HelperAppTest], and that the user cannot tick for the helper
 * in `SeenByHelperScreenTest`.
 *
 * API: no new parameters. The opened task has the phone's tick list with its [SubtaskTags], under the words of
 * `task_form_subtasks`; the form has the phone's section with its [TaskFormTags]. [HelperTags] gains
 * `SUBTASKS_READ_ONLY`, the line below a list that cannot be ticked. A row in Plan says `subtask_progress`.
 *
 * New Danish string for the owner to read: `helper_subtasks_read_only` ("Du kan se fluebenene, men ikke ændre dem.").
 *
 * Readings:
 * - Plan says "1 af 3 delopgaver færdige" in words, as it says everything else about a task, and not with the phone's
 *   thin bar. The bar would push the numbers below the title, and its place for a screen reader lies over the lines
 *   beside it.
 * - A tick is sent at the press and shows at once, as on the phone and as the helper's settings do. Several in a row
 *   are all sent, in order. One that was not done goes back, and why is said in the sheet, or on the page when the
 *   sheet is closed by then.
 * - A list that cannot be ticked says so in words and has no controls, as what the helper may not do is hidden
 *   (AC-22). That is without "Mark tasks done or skipped", and when the task is done, skipped, waiting or over.
 * - "Er hele opgaven færdig?" is not asked: slice 006 AC-11 has it for the user's own tick on the phone, and "Udført"
 *   stands in the same sheet.
 * - Text typed as a new subtask but not added is saved with the form, as on the phone.
 * - A list the helper has not changed is saved as it is in the plan by then, so an edit of something else does not
 *   undo what the user did to it meanwhile. One the helper has changed is saved as in the form, as on the phone.
 */
@OptIn(ExperimentalTestApi::class)
class HelperSubtasksScreenTest {
    private val fixtures = HelperScreenFixtures
    private val plan = fixtures.plan.withSteps(done = listOf("s1"))
    private val withoutMark = PermissionPreset.CO_PLANNER.permissions

    private fun with(
        plan: HelperPlan = this.plan,
        permissions: Set<Permission> = PermissionPreset.FULL_SUPPORT.permissions,
    ): HelperPlanState.Shown {
        val shown = fixtures.shown(plan.copy(permissions = permissions.sorted()))
        return shown.copy(connection = shown.connection.copy(permissions = permissions.sorted()))
    }

    private fun on(
        size: DpSize,
        area: HelperArea,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = runComposeUiTest { test(HelperPage(this, size, with()).open(area)) }

    private fun onPlan(test: ComposeUiTest.(HelperPage) -> Unit) =
        listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { on(it, HelperArea.PLAN, test) }

    private fun onTasks(test: ComposeUiTest.(HelperPage) -> Unit) = on(HelperPage.PHONE, HelperArea.TASKS, test)

    private fun ComposeUiTest.open(task: HelperTaskDto) = choose(HelperTags.task(task.id, TODAY))

    private fun ComposeUiTest.show(
        page: HelperPage,
        state: HelperPlanState,
    ) {
        page.state = state
        waitForIdle()
    }

    private fun ComposeUiTest.tick(id: String) = choose(SubtaskTags.tick(id))

    private fun ComposeUiTest.assertTicked(vararg ids: String) =
        steps.forEach {
            val node = onNodeWithTag(SubtaskTags.tick(it.id))
            if (it.id in ids) node.assertIsOn() else node.assertIsOff()
        }

    private fun mark(
        id: String,
        done: Boolean = true,
    ) = listOf<Action>(Action.MarkSubtask("", tidy.id, TODAY, id, done))

    private fun ComposeUiTest.edit(task: HelperTaskDto) {
        choose(HelperTags.listed(task.id))
        choose(HelperTags.TASK_EDIT)
    }

    private fun ComposeUiTest.typeNew(title: String) {
        onNodeWithTag(TaskFormTags.SUBTASK_NEW).performScrollTo().performTextInput(title)
        waitForIdle()
    }

    private fun HelperPage.sentTask() = assertIs<Action.EditTask>(sent.last().single()).task

    @Test
    fun `AC-47 AC-44 an open task lists its subtasks in order and says of each whether it is done`() =
        onPlan {
            open(tidy)
            assertTrue(words(Res.string.task_form_subtasks) in says(HelperTags.DETAILS))
            val states = listOf(true, false, false)
            steps.zip(states).forEach { (step, isDone) ->
                val state = if (isDone) Res.string.subtask_state_done else Res.string.subtask_state_not_done
                val said = says(SubtaskTags.tick(step.id))
                assertTrue(step.title in said && said.trim().endsWith(words(state)), said)
            }
            assertTicked("s1")
            val tops = steps.map { onNodeWithTag(SubtaskTags.tick(it.id)).fetchSemanticsNode().positionInRoot.y }
            assertEquals(tops.sorted().distinct(), tops)
            assertFalse(isShown(HelperTags.SUBTASKS_READ_ONLY))
            choose(HelperTags.DETAILS_CLOSE)

            open(shopping)
            assertFalse(isShown(SubtaskTags.LIST))
            assertFalse(words(Res.string.task_form_subtasks) in says(HelperTags.DETAILS))
        }

    @Test
    fun `AC-47 AC-29 ticks show at once are all sent in order and can be taken back`() =
        onPlan { page ->
            val gate = CompletableDeferred<Unit>()
            page.answer = {
                gate.await()
                HelperSendResult.Done
            }
            open(tidy)
            tick("s2")
            assertTicked("s1", "s2")
            tick("s3")
            assertTicked("s1", "s2", "s3")
            gate.complete(Unit)
            waitForIdle()

            assertEquals(listOf(mark("s2"), mark("s3")), page.sent)
            assertTicked("s1", "s2", "s3")
            assertTrue(isShown(HelperTags.DETAILS))
            assertFalse(isShown(SubtaskTags.DONE_QUESTION), "only the user is asked, on the phone")

            tick("s1")
            assertEquals(mark("s1", done = false), page.sent.last())
            assertTicked("s2", "s3")

            // The user has taken back one of them meanwhile.
            val later = with(fixtures.plan.withSteps(done = listOf("s2")))
            show(page, later.copy(fetchedAt = FETCHED + 1.minutes))
            assertTicked("s2")
        }

    @Test
    fun `AC-47 AC-29 a tick that was not done goes back and the sheet says why`() =
        onPlan { page ->
            open(tidy)
            mapOf(
                HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) to Res.string.helper_send_refused,
                HelperSendResult.NoAccess to Res.string.helper_send_not_allowed,
                HelperSendResult.NoAnswer to Res.string.helper_send_no_answer,
            ).forEach { (result, problem) ->
                page.answer = { result }
                tick("s2")
                assertTicked("s1")
                assertEquals(words(problem), says(HelperTags.SEND_PROBLEM).trim())
            }
            page.answer = { HelperSendResult.Done }
            tick("s2")
            assertTicked("s1", "s2")
            assertFalse(isShown(HelperTags.SEND_PROBLEM))

            val gate = CompletableDeferred<Unit>()
            page.answer = {
                gate.await()
                HelperSendResult.Refused(RejectReason.NOT_APPLICABLE)
            }
            tick("s3")
            choose(HelperTags.DETAILS_CLOSE)
            gate.complete(Unit)
            waitForIdle()
            assertEquals(words(Res.string.helper_send_refused), says(HelperTags.SEND_PROBLEM).trim())
            assertTrue(isShown(HelperTags.SEND_PROBLEM_OK), "it is said on the page")
        }

    @Test
    fun `AC-47 AC-22 ticks that cannot be changed are read with words for it and nothing to press`() =
        onPlan { page ->
            open(tidy)
            val done =
                plan.occurrences.map {
                    if (it.taskId == tidy.id) it.copy(status = OccurrenceStatus.DONE) else it
                }
            listOf(with(permissions = withoutMark), with(plan.copy(occurrences = done))).forEach { state ->
                show(page, state)
                val line = says(HelperTags.SUBTASKS_READ_ONLY).trim()
                assertEquals("Du kan se fluebenene, men ikke ændre dem.", line)
                assertEquals(words(Res.string.helper_subtasks_read_only), line)
                steps.forEach { onNodeWithTag(SubtaskTags.tick(it.id)).assertHasNoClickAction() }
                val said = steps.map { says(SubtaskTags.tick(it.id)).trim() }
                val notDone = words(Res.string.subtask_state_not_done)
                assertEquals(listOf(false, true, true), said.map { it.endsWith(notDone) }, "$said")
                assertTrue(said.zip(steps).all { (words, step) -> step.title in words }, "$said")
            }
            assertEquals(emptyList(), page.sent)
        }

    @Test
    fun `AC-44 a subtask is ticked with the keyboard and keeps the focus`() =
        runComposeUiTest {
            val page = HelperPage(this, state = with()).open(HelperArea.PLAN)
            open(tidy)
            val step = onNodeWithTag(SubtaskTags.tick("s2"))
            step.performScrollTo().requestFocus()
            repeat(2) {
                step.performKeyInput { pressKey(Key.Enter) }
                waitForIdle()
            }

            assertEquals(listOf(mark("s2"), mark("s2", done = false)), page.sent)
        }

    @Test
    fun `AC-47 a row in Plan says how many subtasks are done unless the user has turned that off`() =
        onPlan { page ->
            val progress = words(Res.string.subtask_progress, 1, steps.size)
            assertTrue(progress in says(HelperTags.task(tidy.id, TODAY)))
            assertEquals(1, pageSays().split(progress).size - 1, "the other tasks have no subtasks")

            show(page, with(plan.copy(viewSettings = plan.viewSettings.copy(subtaskProgress = false))))
            assertFalse(progress in pageSays())
        }

    @Test
    fun `AC-47 AC-30 the form adds renames and removes subtasks and changes nothing else`() =
        onTasks { page ->
            edit(tidy)
            choose(TaskFormTags.MORE)
            onNodeWithTag(TaskFormTags.subtask("s1")).performScrollTo().performTextReplacement("Samle legetøj")
            choose(TaskFormTags.subtaskRemove("s2"))
            typeNew("Lufte ud")
            choose(TaskFormTags.SUBTASK_ADD)
            // Typed but not added.
            typeNew("Tænde lys")
            choose(TaskFormTags.SAVE)

            val sent = page.sentTask()
            val titles = listOf("Samle legetøj", steps[2].title, "Lufte ud", "Tænde lys")
            assertEquals(titles, sent.subtasks.map { it.title })
            assertEquals(listOf("s1", "s3"), sent.subtasks.take(2).map { it.id })
            assertEquals(4, sent.subtasks.distinctBy { it.id }.size)
            assertEquals(listOf(tidy.title, tidy.date, false), listOf(sent.title, sent.date, sent.private))
            assertFalse(isShown(TaskFormTags.SAVE))

            choose(HelperTags.TASK_ADD)
            onNodeWithTag(TaskFormTags.TITLE).performTextInput("Bage")
            choose(TaskFormTags.MORE)
            typeNew("Finde opskrift")
            choose(TaskFormTags.SAVE)
            val added = assertIs<Action.AddTask>(page.sent.last().single()).task
            assertEquals(listOf("Finde opskrift"), added.subtasks.map { it.title })
        }

    @Test
    fun `AC-47 subtasks changed for only this time are changed for all times and the form says so`() =
        onTasks { page ->
            val daily = plan.tasks.single { it.id == tidy.id }.copy(repeat = RepeatRuleDto.Daily)
            show(page, with(plan.copy(tasks = plan.tasks.filter { it.id != tidy.id } + daily)))
            edit(tidy)
            choose(TaskFormTags.ONLY_THIS_TIME)
            choose(TaskFormTags.MORE)
            assertEquals(words(Res.string.task_form_subtasks_all_times), says(TaskFormTags.SUBTASKS_ALL_TIMES).trim())
            choose(TaskFormTags.subtaskRemove("s1"))
            choose(TaskFormTags.SAVE)

            val sent = page.sentTask()
            assertEquals(steps.drop(1), sent.subtasks)
            assertEquals(daily.title to daily.repeat, sent.title to sent.repeat)
        }

    @Test
    fun `AC-47 an edit of something else keeps what the user did to the subtasks meanwhile`() =
        onTasks { page ->
            edit(tidy)
            onNodeWithTag(TaskFormTags.TITLE).performTextReplacement("Ryd skabet op")
            val byUser = listOf(steps[1], SubtaskDto("s9", "Lufte ud"))
            val tasks = plan.tasks.map { if (it.id == tidy.id) it.copy(subtasks = byUser) else it }
            show(page, with(plan.copy(tasks = tasks)))
            choose(TaskFormTags.SAVE)

            val sent = page.sentTask()
            assertEquals("Ryd skabet op" to byUser, sent.title to sent.subtasks)
        }
}
