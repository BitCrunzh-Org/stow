package app.stow.ui.task

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.SubtaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_subtask_new
import app.stow.ui.resources.task_form_subtask_remove
import app.stow.ui.resources.task_form_subtasks
import app.stow.ui.resources.task_form_subtasks_all_times
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-4 the "Delopgaver" section of the add and edit sheet (spec 006 AC-8: under "More", a list of the subtasks with
 * a remove button each and a "Tilføj delopgave" field; also on "Only this time", where the sheet says the changes
 * apply to the whole task, "Gælder alle gange"; AC-1 at most 20 subtasks), as Compose UI tests on the JVM target.
 * The sheet stays stateless: it shows a `TaskFormState` and reports what the user does (see
 * [TaskFormFlowSubtasksTest] for `TaskForm.subtasks`, `TaskFormState.newSubtaskText` and the four
 * `TaskFormActions` functions `newSubtaskText`, `addSubtask`, `renameSubtask`, `removeSubtask`).
 *
 * API assumed (names chosen here), in `TaskFormTags`:
 * - `SUBTASKS`: the section under More (any scope), headed `task_form_subtasks` ("Delopgaver").
 * - `fun subtask(id: String)`: a subtask's row, a text field showing its title; changing the text reports
 *   `renameSubtask(id, text)`.
 * - `fun subtaskRemove(id: String)`: its remove button, read by the screen reader as
 *   `task_form_subtask_remove` with the subtask's title ("Fjern delopgave %1$s").
 * - `SUBTASK_NEW`: the "Tilføj delopgave" text field (`task_form_subtask_new` as its label or placeholder),
 *   showing `newSubtaskText`; typing reports `newSubtaskText(text)`.
 * - `SUBTASK_ADD`: the button that adds the typed text (reports `addSubtask()`), with `task_form_subtask_new` as
 *   text or screen reader label.
 *   With 20 subtasks, `SUBTASK_NEW` and `SUBTASK_ADD` are hidden or disabled (either reading passes).
 * - `SUBTASKS_ALL_TIMES`: the note `task_form_subtasks_all_times` ("Gælder alle gange"), on "Only this time" only.
 */
@OptIn(ExperimentalTestApi::class)
class TaskFormSubtasksScreenTest {
    private val taps = mutableListOf<String>()

    private val recorder =
        object : TaskFormActions by noActions<TaskFormActions>() {
            override fun newSubtaskText(text: String) {
                taps += "text $text"
            }

            override fun addSubtask() {
                taps += "add"
            }

            override fun renameSubtask(
                id: String,
                title: String,
            ) {
                taps += "rename $id $title"
            }

            override fun removeSubtask(id: String) {
                taps += "remove $id"
            }
        }

    private val shoes = SubtaskDto("sub-shoes", "Tag sko på")
    private val keys = SubtaskDto("sub-keys", "Find nøgler")

    private val newForm: TaskForm =
        TaskForms.add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")

    private val seriesForm: TaskForm =
        newForm.copy(scope = FormScope.SERIES, title = "Gåtur", subtasks = listOf(shoes, keys))

    private val onceForm: TaskForm = seriesForm.copy(scope = FormScope.ONCE, repeatDate = TODAY)

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private fun ComposeUiTest.show(
        form: TaskForm = seriesForm,
        moreShown: Boolean = true,
        newSubtaskText: String = "",
    ) {
        val state = TaskFormState(form = form, moreShown = moreShown, newSubtaskText = newSubtaskText)
        setContent { TaskFormScreen(state, recorder) }
    }

    /** What a node shows and what the screen reader reads for it. */
    private fun ComposeUiTest.words(tag: String): String {
        val node = onNodeWithTag(tag).performScrollTo()
        return node.shownText() + " " + node.screenReaderLabel()
    }

    /** True when [tag] is not on screen or is shown disabled. */
    private fun ComposeUiTest.unavailable(tag: String): Boolean {
        val nodes = onAllNodesWithTag(tag).fetchSemanticsNodes()
        return nodes.isEmpty() || nodes.all { SemanticsProperties.Disabled in it.config }
    }

    @Test
    fun `AC-8 More shows a Delopgaver section`() =
        runComposeUiTest {
            show()

            val section = words(TaskFormTags.SUBTASKS)
            assertTrue(text(Res.string.task_form_subtasks) in section, section)
        }

    @Test
    fun `AC-8 the Delopgaver section waits behind More`() =
        runComposeUiTest {
            show(moreShown = false)

            onNodeWithTag(TaskFormTags.SUBTASKS).assertDoesNotExist()
        }

    @Test
    fun `AC-8 the add sheet has the Delopgaver section with the Tilfoej delopgave field`() =
        runComposeUiTest {
            show(newForm)

            onNodeWithTag(TaskFormTags.SUBTASKS).performScrollTo().assertExists()
            onNodeWithTag(TaskFormTags.SUBTASK_NEW).performScrollTo().assertIsEnabled()
        }

    @Test
    fun `AC-8 the edit sheet lists each subtask with its title`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskFormTags.subtask(shoes.id)).performScrollTo().assertTextContains("Tag sko på")
            onNodeWithTag(TaskFormTags.subtask(keys.id)).performScrollTo().assertTextContains("Find nøgler")
        }

    @Test
    fun `AC-8 the subtasks are listed in their order`() =
        runComposeUiTest {
            show()

            val first = onNodeWithTag(TaskFormTags.subtask(shoes.id)).performScrollTo().getUnclippedBoundsInRoot()
            val second = onNodeWithTag(TaskFormTags.subtask(keys.id)).getUnclippedBoundsInRoot()
            assertTrue(first.top < second.top, "$first should be above $second")
        }

    @Test
    fun `AC-8 each subtask has a remove button that reports it`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskFormTags.subtaskRemove(keys.id)).performScrollTo().performClick()

            assertEquals(listOf("remove ${keys.id}"), taps)
        }

    @Test
    fun `AC-8 changing a subtask's text reports the rename`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskFormTags.subtask(shoes.id)).performScrollTo().performTextReplacement("Tag gode sko på")

            assertEquals("rename ${shoes.id} Tag gode sko på", taps.last())
        }

    @Test
    fun `AC-8 typing in the Tilfoej delopgave field reports the text`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskFormTags.SUBTASK_NEW).performScrollTo().performTextInput("Tag jakke på")

            assertEquals("text Tag jakke på", taps.last())
        }

    @Test
    fun `AC-8 the Tilfoej delopgave field shows the typed text`() =
        runComposeUiTest {
            show(newSubtaskText = "Tag jakke på")

            onNodeWithTag(TaskFormTags.SUBTASK_NEW).performScrollTo().assertTextContains("Tag jakke på")
        }

    @Test
    fun `AC-8 the add button reports adding the typed subtask`() =
        runComposeUiTest {
            show(newSubtaskText = "Tag jakke på")

            onNodeWithTag(TaskFormTags.SUBTASK_ADD).performScrollTo().performClick()

            assertEquals(listOf("add"), taps)
        }

    @Test
    fun `AC-8 with 20 subtasks the Tilfoej delopgave field is hidden or disabled`() =
        runComposeUiTest {
            val full = (1..20).map { SubtaskDto("sub-$it", "Trin $it") }
            show(seriesForm.copy(subtasks = full))

            onNodeWithTag(TaskFormTags.SUBTASKS).performScrollTo()
            assertTrue(unavailable(TaskFormTags.SUBTASK_NEW), "the add field is still offered")
            assertTrue(unavailable(TaskFormTags.SUBTASK_ADD), "the add button is still offered")
        }

    @Test
    fun `AC-8 with 19 subtasks one more can still be added`() =
        runComposeUiTest {
            val almost = (1..19).map { SubtaskDto("sub-$it", "Trin $it") }
            show(seriesForm.copy(subtasks = almost), newSubtaskText = "Trin 20")

            onNodeWithTag(TaskFormTags.SUBTASK_NEW).performScrollTo().assertIsEnabled()
            onNodeWithTag(TaskFormTags.SUBTASK_ADD).performScrollTo().assertIsEnabled()
        }

    @Test
    fun `AC-8 Only this time shows the Delopgaver section with the task's subtasks`() =
        runComposeUiTest {
            show(onceForm)

            onNodeWithTag(TaskFormTags.SUBTASKS).performScrollTo().assertExists()
            onNodeWithTag(TaskFormTags.subtask(shoes.id)).performScrollTo().assertTextContains("Tag sko på")
            onNodeWithTag(TaskFormTags.SUBTASK_NEW).performScrollTo().assertExists()
        }

    @Test
    fun `AC-8 Only this time says the subtask changes apply to all times`() =
        runComposeUiTest {
            show(onceForm)

            val note = words(TaskFormTags.SUBTASKS_ALL_TIMES)
            assertTrue(text(Res.string.task_form_subtasks_all_times) in note, note)
        }

    @Test
    fun `AC-8 the edit sheet for all times has no Gaelder alle gange note`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskFormTags.SUBTASKS_ALL_TIMES).assertDoesNotExist()
        }

    @Test
    fun `AC-8 the add sheet has no Gaelder alle gange note`() =
        runComposeUiTest {
            show(newForm)

            onNodeWithTag(TaskFormTags.SUBTASKS_ALL_TIMES).assertDoesNotExist()
        }

    // Screen reader labels

    @Test
    fun `AC-8 the screen reader reads each remove button with its subtask's title`() =
        runComposeUiTest {
            show()

            val label = onNodeWithTag(TaskFormTags.subtaskRemove(shoes.id)).performScrollTo().screenReaderLabel()
            assertEquals(text(Res.string.task_form_subtask_remove, "Tag sko på"), label)
        }

    @Test
    fun `AC-8 the screen reader reads the Tilfoej delopgave field by its name`() =
        runComposeUiTest {
            show()

            val field = words(TaskFormTags.SUBTASK_NEW)
            assertTrue(text(Res.string.task_form_subtask_new) in field, field)
        }

    @Test
    fun `AC-8 the screen reader reads the add button by its name`() =
        runComposeUiTest {
            show(newSubtaskText = "Tag jakke på")

            val button = words(TaskFormTags.SUBTASK_ADD)
            assertTrue(text(Res.string.task_form_subtask_new) in button, button)
        }

    @Test
    fun `AC-8 the screen reader reads a subtask row by its title`() =
        runComposeUiTest {
            show()

            val row = words(TaskFormTags.subtask(keys.id))
            assertTrue("Find nøgler" in row, row)
        }
}
