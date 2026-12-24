package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.sync.ShownPlan
import app.stow.client.views.DayChip
import app.stow.client.views.FormSave
import app.stow.client.views.TaskForms
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures.FETCHED
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.add_task
import app.stow.ui.resources.checkin_let_go_question
import app.stow.ui.resources.helper_delete_all_times
import app.stow.ui.resources.helper_send_gone
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.task_form_helper_no_alerts
import app.stow.ui.task.TaskFormTags
import app.stow.ui.task.alertAfter
import app.stow.ui.task.ifNotDone
import org.jetbrains.compose.resources.StringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * Slice 005 T-13, second part: the helper adds, edits and deletes (AC-14, AC-22, AC-27, AC-30, AC-32), at 09:00 on
 * Monday 14 December. Which buttons each permission gives is in `HelperFrameTest`, the sending in
 * `HelperActionSenderTest`, and both together in [HelperAppTest].
 *
 * API: `HelperFrame` gains `sendActions: suspend (List<Action>) -> HelperSendResult` after `onSignOut`, given
 * actions with `clientActionId = ""`. [HelperTags] gains `TASK_ADD` (in the Tasks area), `TASK_EDIT` and
 * `TASK_DELETE` (in the details), `DELETE_DIALOG`, `DELETE_CONFIRM`, `DELETE_CANCEL` and `SEND_PROBLEM` (why it was
 * not done, in the form or the question). The form is the phone's, with its `TaskFormTags`.
 *
 * Strings: the phone's `add_task`, `task_sheet_edit` ("Ret"), `task_sheet_delete` ("Slet") and `checkin_let_go_*`
 * for the question. New Danish ones for the owner to read: `helper_send_not_allowed` ("Det må du ikke længere. Intet
 * er ændret."), `helper_send_gone` ("Opgaven er her ikke længere."), `helper_send_refused` ("Det kunne ikke lade sig
 * gøre. Se på planen, og prøv igen.") and `helper_send_no_answer` ("Vi ved ikke, om det nåede frem. Prøv igen om
 * lidt."). T-14 adds `helper_delete_all_times` ("Alle gange bliver slettet.") to the question for a repeating task.
 *
 * Readings:
 * - The helper gets every field of a task but Private and the subtasks, so the form hides those two and has the
 *   reminders. T-25 adds "Alert helper if late" and "Tell the helper" (AC-42), always, as the one who fills in the form
 *   is the helper. `TaskFormHelperFieldsScreenTest` tests the fields. Without "Get alerts" in the plan's permissions
 *   the form says so to the helper, never in the words the user gets.
 * - A new task can be set Anchored on and off until it is saved. For one that is Anchored there is no switch, and
 *   choosing another type does not unanchor it.
 * - "Only this time" moves a task when its day or time changes. So both are hidden there without "Move tasks", and
 *   for an Anchored task, which would first have to be unanchored.
 * - A series opened without a time in the plan has no "this time", so its form opens without the question (not
 *   pinned).
 * - A form whose task has left the plan stays open and says so at Save. Without any plan it closes (AC-5).
 */
@OptIn(ExperimentalTestApi::class)
class HelperTaskFormScreenTest {
    private val fixtures = HelperScreenFixtures
    private val dentist =
        fixtures.dentist.copy(anchored = true, alertHelperAfterMinutes = 30, ifNotDone = IfNotDone.TELL_HELPER)
    private val medicine = fixtures.medicine.copy(repeat = RepeatRuleDto.Daily)
    private val laundry = fixtures.laundry.copy(repeat = RepeatRuleDto.Weekdays(listOf(TODAY.dayOfWeek)))
    private val tidy = fixtures.tidy.copy(addedByHelper = true)
    private val tasks = listOf(dentist, medicine, laundry, tidy, fixtures.shopping)
    private val plan =
        fixtures.plan.copy(
            tasks = tasks,
            occurrences =
                fixtures.plan.occurrences
                    .filter { seen -> tasks.any { it.id == seen.taskId } }
                    .map { it.copy(status = OccurrenceStatus.PLANNED) },
        )

    private fun with(
        permissions: Set<Permission>,
        inSetup: Boolean = false,
        plan: HelperPlan = this.plan,
    ): HelperPlanState.Shown {
        val setup = if (inSetup) setOf(Permission.ADD_TASKS, Permission.EDIT_ALL, Permission.CHANGE_CAPACITY) else null
        val until = if (inSetup) FETCHED + 5.hours else null
        val now = shown(plan.copy(permissions = (permissions + setup.orEmpty()).sorted()))
        return now.copy(connection = now.connection.copy(permissions = permissions.sorted(), setupUntil = until))
    }

    private fun onTasks(
        state: HelperPlanState = shown(plan),
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = runComposeUiTest { test(HelperPage(this, HelperPage.PHONE, state).open(HelperArea.TASKS)) }

    private fun ComposeUiTest.edit(task: HelperTaskDto) {
        choose(HelperTags.listed(task.id))
        choose(HelperTags.TASK_EDIT)
    }

    private fun ComposeUiTest.type(title: String) {
        onNodeWithTag(TaskFormTags.TITLE).performTextReplacement(title)
        waitForIdle()
    }

    private fun ComposeUiTest.typed(): String? {
        val field = onNodeWithTag(TaskFormTags.TITLE).fetchSemanticsNode()
        return field.config.getOrNull(SemanticsProperties.EditableText)?.text
    }

    private fun ComposeUiTest.assertProblem(expected: StringResource) {
        assertEquals(words(expected), says(HelperTags.SEND_PROBLEM).trim())
    }

    private fun HelperPage.sentTask() = assertIs<Action.EditTask>(sent.last().single()).task

    @Test
    fun `AC-22 AC-14 the buttons show only what the helper may do in Tasks and in Plan`() {
        fun ComposeUiTest.buttons() =
            listOf(HelperTags.TASK_EDIT, HelperTags.TASK_DELETE).filter { isShown(it) }.also {
                choose(HelperTags.DETAILS_CLOSE)
            }
        val both = listOf(HelperTags.TASK_EDIT, HelperTags.TASK_DELETE)
        onTasks(with(PermissionPreset.SUPPORT.permissions)) { page ->
            assertEquals(words(Res.string.add_task), says(HelperTags.TASK_ADD).trim())
            choose(HelperTags.listed(tidy.id))
            assertEquals(both, buttons())
            choose(HelperTags.listed(dentist.id))
            assertEquals(emptyList(), buttons())

            choose(HelperTags.area(HelperArea.PLAN))
            choose(HelperTags.task(tidy.id, TODAY))
            assertEquals(both, buttons())
            page.state = with(PermissionPreset.SEE_ONLY.permissions, inSetup = true)
            choose(HelperTags.task(tidy.id, TODAY))
            assertEquals(listOf(HelperTags.TASK_EDIT), buttons())
        }
        onTasks(with(PermissionPreset.SEE_ONLY.permissions)) { assertFalse(isShown(HelperTags.TASK_ADD)) }
    }

    @Test
    fun `AC-27 AC-30 adding uses the phone's form with its defaults and without Private`() =
        onTasks { page ->
            choose(HelperTags.TASK_ADD)
            choose(TaskFormTags.SAVE)
            assertTrue(isShown(TaskFormTags.PROBLEM), "a task needs a title")
            onNodeWithTag(TaskFormTags.TITLE).performTextInput("Køb frimærker")
            choose(TaskFormTags.type(TaskType.HOUSEHOLD))
            choose(TaskFormTags.MORE)
            val hidden = listOf(TaskFormTags.PRIVATE, TaskFormTags.SUBTASKS, TaskFormTags.SUBTASK_NEW)
            assertEquals(emptyList(), hidden.filter { isShown(it) })
            val shown = listOf(TaskFormTags.ANCHORED, TaskFormTags.OWN_REMINDER, TaskFormTags.REPEAT, TaskFormTags.NOTE)
            assertEquals(shown, shown.filter { isShown(it) })
            choose(TaskFormTags.SAVE)

            val added = assertIs<Action.AddTask>(page.sent.single().single())
            val nothing = ShownPlan(emptyList(), emptyList(), emptyList(), null)
            val phone = TaskForms.add(nothing, page.now, added.task.id).withType(TaskType.HOUSEHOLD)
            val expected = FormSave.Send(listOf(added))
            assertEquals<FormSave>(expected, phone.copy(title = "Køb frimærker").save(nothing, page.now))
            assertTrue(added.task.id.isNotBlank())
            assertFalse(isShown(TaskFormTags.SAVE))
        }

    @Test
    fun `AC-42 the helper can choose to be told of a task and sees what is chosen`() =
        onTasks { page ->
            edit(dentist)
            choose(TaskFormTags.MORE)
            onNodeWithTag(TaskFormTags.alertAfter(30)).assertIsSelected()
            onNodeWithTag(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER)).assertIsSelected()
            choose(TaskFormTags.alertAfter(120))
            choose(TaskFormTags.ifNotDone(IfNotDone.NOTHING))
            choose(TaskFormTags.SAVE)
            val changed = page.sentTask()
            assertEquals(120 to IfNotDone.NOTHING, changed.alertHelperAfterMinutes to changed.ifNotDone)

            choose(HelperTags.TASK_ADD)
            onNodeWithTag(TaskFormTags.TITLE).performTextInput("Læge")
            choose(TaskFormTags.type(TaskType.APPOINTMENT))
            choose(TaskFormTags.MORE)
            choose(TaskFormTags.alertAfter(15))
            choose(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER))
            choose(TaskFormTags.SAVE)
            val added = assertIs<Action.AddTask>(page.sent.last().single()).task
            assertEquals(15 to IfNotDone.TELL_HELPER, added.alertHelperAfterMinutes to added.ifNotDone)
        }

    @Test
    fun `AC-42 the form tells the helper when they may not get alerts in words meant for them`() =
        onTasks { page ->
            edit(dentist)
            choose(TaskFormTags.MORE)
            assertFalse(isShown(TaskFormTags.HELPER_NO_ALERTS))

            page.state = with(PermissionPreset.FULL_SUPPORT.permissions - Permission.GET_ALERTS)
            waitForIdle()

            assertEquals("Du må ikke få beskeder lige nu.", says(TaskFormTags.HELPER_NO_ALERTS).trim())
            assertFalse(words(Res.string.task_form_helper_no_alerts) in pageSays())
            onNodeWithTag(TaskFormTags.alertAfter(30)).assertIsSelected()
            onNodeWithTag(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER)).assertIsSelected()
        }

    @Test
    fun `AC-32 an anchored task can change day in its form but is never unanchored`() =
        onTasks { page ->
            edit(dentist)
            choose(TaskFormTags.MORE)
            assertFalse(isShown(TaskFormTags.ANCHORED))
            assertFalse(isShown(TaskFormTags.PRIVATE))
            choose(TaskFormTags.type(TaskType.HOUSEHOLD))
            choose(TaskFormTags.day(DayChip.TOMORROW))
            choose(TaskFormTags.SAVE)

            val task = page.sentTask()
            assertEquals(listOf(TaskType.HOUSEHOLD, TUESDAY, true), listOf(task.type, task.date, task.anchored))
            // Household is open for the day, so there is no time to be late for.
            assertEquals(null to IfNotDone.TELL_HELPER, task.alertHelperAfterMinutes to task.ifNotDone)

            edit(tidy)
            choose(TaskFormTags.MORE)
            choose(TaskFormTags.ANCHORED)
            choose(TaskFormTags.SAVE)
            assertTrue(page.sentTask().anchored)
        }

    @Test
    fun `AC-27 AC-32 a series asks for only this time and moves only what the helper may move`() {
        val today = TaskFormTags.day(DayChip.TODAY)
        onTasks { page ->
            edit(medicine)
            choose(TaskFormTags.ONLY_THIS_TIME)
            assertFalse(isShown(today) || isShown(TaskFormTags.TIME), "one time of an anchored task cannot move")
            type("Medicin med mad")
            choose(TaskFormTags.SAVE)
            val once = Action.EditOccurrence("", medicine.id, TODAY, title = "Medicin med mad")
            assertEquals(listOf<Action>(once), page.sent.single())

            edit(medicine)
            choose(TaskFormTags.ALL_LATER_TIMES)
            type("Piller")
            choose(TaskFormTags.SAVE)
            assertEquals("Piller" to true, page.sentTask().let { it.title to it.anchored })

            edit(laundry)
            choose(TaskFormTags.ONLY_THIS_TIME)
            choose(TaskFormTags.day(DayChip.TOMORROW))
            choose(TaskFormTags.SAVE)
            assertEquals(TUESDAY, assertIs<Action.MoveByHand>(page.sent.last().single()).toDate)
        }
        onTasks(with(setOf(Permission.SEE_PLAN, Permission.EDIT_ALL))) {
            edit(laundry)
            choose(TaskFormTags.ONLY_THIS_TIME)
            assertFalse(isShown(today) || isShown(TaskFormTags.ADD_TIME))
        }
    }

    @Test
    fun `AC-29 what the server did not do is said in words and the form keeps what was typed`() =
        onTasks { page ->
            edit(tidy)
            type("Ryd skabet op")
            val problems =
                mapOf(
                    HelperSendResult.NoAnswer to Res.string.helper_send_no_answer,
                    HelperSendResult.Refused(RejectReason.TASK_NOT_FOUND) to Res.string.helper_send_gone,
                    HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) to Res.string.helper_send_refused,
                    HelperSendResult.Refused(RejectReason.NOT_ALLOWED) to Res.string.helper_send_not_allowed,
                )
            assertEquals(problems.size, problems.values.distinctBy { words(it) }.size)
            problems.forEach { (result, words) ->
                page.answer = { result }
                choose(TaskFormTags.SAVE)
                assertProblem(words)
                assertEquals("Ryd skabet op", typed())
            }

            page.answer = { HelperSendResult.Done }
            choose(TaskFormTags.SAVE)
            assertFalse(isShown(TaskFormTags.TITLE))
            assertEquals(1, page.sent.distinct().size)
        }

    @Test
    fun `AC-29 a form stays open when the rights or the task go and closes when the plan does`() =
        onTasks { page ->
            edit(tidy)
            type("Ryd skabet op")
            page.state = with(PermissionPreset.SEE_ONLY.permissions)
            waitForIdle()
            page.answer = { HelperSendResult.Refused(RejectReason.NOT_ALLOWED) }
            choose(TaskFormTags.SAVE)
            assertProblem(Res.string.helper_send_not_allowed)

            page.answer = { HelperSendResult.Refused(RejectReason.TASK_NOT_FOUND) }
            page.state = shown(plan.copy(tasks = plan.tasks - tidy))
            waitForIdle()
            choose(TaskFormTags.SAVE)
            assertProblem(Res.string.helper_send_gone)
            assertEquals("Ryd skabet op", typed())

            page.state = HelperPlanState.Paused(TUESDAY)
            waitForIdle()
            assertFalse(isShown(TaskFormTags.TITLE))
        }

    @Test
    fun `AC-30 AC-44 deleting asks once and is done only when the server says so`() =
        onTasks { page ->
            val allTimes = words(Res.string.helper_delete_all_times)
            choose(HelperTags.listed(laundry.id))
            choose(HelperTags.TASK_DELETE)
            assertTrue(allTimes in says(HelperTags.DELETE_DIALOG), "it repeats")
            choose(HelperTags.DELETE_CANCEL)
            choose(HelperTags.DETAILS_CLOSE)

            choose(HelperTags.listed(tidy.id))
            choose(HelperTags.TASK_DELETE)
            assertFalse(allTimes in says(HelperTags.DELETE_DIALOG), "there is only one time")
            assertTrue(words(Res.string.checkin_let_go_question, tidy.title) in says(HelperTags.DELETE_DIALOG))
            choose(HelperTags.DELETE_CANCEL)
            choose(HelperTags.TASK_DELETE)
            onNodeWithTag(HelperTags.DELETE_DIALOG).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertFalse(isShown(HelperTags.DELETE_DIALOG))
            assertEquals(emptyList(), page.sent)

            page.answer = { HelperSendResult.NoAnswer }
            choose(HelperTags.TASK_DELETE)
            choose(HelperTags.DELETE_CONFIRM)
            assertProblem(Res.string.helper_send_no_answer)

            page.answer = { HelperSendResult.Done }
            choose(HelperTags.DELETE_CONFIRM)
            assertEquals(List(2) { listOf<Action>(Action.DeleteTask("", tidy.id)) }, page.sent)
            assertFalse(isShown(HelperTags.DELETE_DIALOG) || isShown(HelperTags.DETAILS))
        }

    @Test
    fun `AC-44 Escape closes the form without sending and the keyboard is back on the page`() =
        onTasks { page ->
            choose(HelperTags.TASK_ADD)
            onNodeWithTag(TaskFormTags.TITLE).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()

            assertFalse(isShown(TaskFormTags.TITLE))
            assertEquals(emptyList(), page.sent)
            onNodeWithTag(HelperTags.TASK_ADD).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertTrue(isShown(TaskFormTags.TITLE), "the focus did not come back to the button")
        }
}
