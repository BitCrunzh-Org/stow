package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.sync.ShownPlan
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.at
import kotlin.test.Test

/**
 * T-10 Make smaller on the edit sheet (spec 004 AC-18: "the title ready to rename"): while
 * `TaskFormState.focusTitle` is true the title field of an edit form has the focus, so the keyboard is
 * ready; a plain edit form does not take it. See [TaskFormFlowSmallerTest] for the flow side.
 *
 * Reading chosen: "ready to rename" is checked as the focus on the title field; whether the old title is
 * also selected is the implementer's choice.
 */
@OptIn(ExperimentalTestApi::class)
class TaskFormSmallerScreenTest {
    private val noPlan = ShownPlan(emptyList(), emptyList(), emptyList(), null)

    private val editForm: TaskForm =
        TaskForms.add(noPlan, at(15, 0), "task-laundry").copy(scope = FormScope.SERIES, title = "Vasketøj")

    private fun ComposeUiTest.show(state: TaskFormState) {
        val actions = noActions<TaskFormActions>()
        setContent { TaskFormScreen(state, actions) }
    }

    @Test
    fun `AC-18 after Make smaller the title field of the edit form has the focus`() =
        runComposeUiTest {
            show(TaskFormState(form = editForm, focusTitle = true))

            waitForIdle()
            onNodeWithTag(TaskFormTags.TITLE).assertIsFocused()
        }

    @Test
    fun `AC-18 a plain edit form leaves the focus off the title`() =
        runComposeUiTest {
            show(TaskFormState(form = editForm))

            waitForIdle()
            onNodeWithTag(TaskFormTags.TITLE).assertIsNotFocused()
        }
}
