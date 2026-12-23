package app.stow.ui.task

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import app.stow.api.Action
import app.stow.client.sync.ShownPlan
import app.stow.client.views.DayChip
import app.stow.client.views.FormSave
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.domain.TaskType
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-1a the task form and the keyboard (spec 005 AC-44; `spike.md` finding 2). When the form opens over a page,
 * the keyboard follows: focus leaves the page, Tab and Shift+Tab stay in the form, and Escape does what the
 * Close button does. When it has closed, the page has the keyboard back. No new names: the form is
 * `TaskFormScreen`, laid over the page in a `Box` as the apps do.
 *
 * Readings chosen:
 * - A plain edit form takes the keyboard without putting it in the title field, so no on-screen keyboard
 *   pops up on a phone (spec 004 AC-18, [TaskFormSmallerScreenTest]). Where it lands is not pinned.
 * - Tab goes round: from the form's last control to its first, and Shift+Tab the other way.
 * - Tab in the Note field, which has several lines, moves on as in any other field and is not typed.
 * - Escape in the date picker is the picker's own. That the picker closes on it is seen in a browser only, as
 *   the JVM test window does not pass Escape on to dialogs.
 * - What Escape does while the unanchor question is asked is not pinned; the spec does not say.
 */
@OptIn(ExperimentalTestApi::class)
class TaskFormKeyboardTest {
    private val taps = mutableListOf<String>()
    private var state by mutableStateOf(TaskFormState())

    /** Reports what is used here, and closes as the real form does. */
    private val actions =
        object : TaskFormActions by noActions<TaskFormActions>() {
            override fun title(text: String) {
                taps += "title $text"
            }

            override fun change(form: TaskForm) {
                taps += "note ${form.note}"
            }

            override fun dayChip(chip: DayChip) {
                taps += "chip $chip"
            }

            override fun save() {
                taps += "save"
            }

            override fun close() {
                taps += "close"
                state = TaskFormState()
            }
        }

    private val noPlan = ShownPlan(emptyList(), emptyList(), emptyList(), null)
    private val newForm: TaskForm = TaskForms.add(noPlan, at(15, 0), "task-new-1")
    private val adding = TaskFormState(form = newForm)
    private val editing = TaskFormState(form = newForm.copy(scope = FormScope.SERIES, title = "Vasketøj"))
    private val askingScope = TaskFormState(askScopeFor = "occ-walk")

    private val askingUnanchor: TaskFormState
        get() {
            val move = Action.MoveByHand("", "task-medicine", TODAY, FRIDAY, LocalTime(20, 0))
            val form = newForm.copy(scope = FormScope.ONCE, repeatDate = TODAY, title = "Medicin", day = FRIDAY)
            val ask = FormSave.AskUnanchor("task-medicine", "Medicin", null, move)
            return TaskFormState(form = form, dayChip = DayChip.PICK, askUnanchor = ask)
        }

    /** A page with a control at the top and one at the bottom, and the task form over it. */
    private fun ComposeUiTest.showPage() {
        setContent {
            Box(Modifier.fillMaxSize()) {
                Column {
                    Button(onClick = { taps += "page" }, Modifier.testTag(PAGE_FIRST)) { Text("Tilføj") }
                    Button(onClick = { taps += "page" }, Modifier.testTag(PAGE_LAST)) { Text("Kalender") }
                }
                TaskFormScreen(state, actions)
            }
        }
    }

    /** Opens the form while a control on the page has the keyboard, as when it was opened with Enter. */
    private fun ComposeUiTest.openOverPage(opened: TaskFormState) {
        showPage()
        onNodeWithTag(PAGE_FIRST).requestFocus()
        onNodeWithTag(PAGE_FIRST).assertIsFocused()
        state = opened
        waitForIdle()
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.pressShiftTab() {
        onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        waitForIdle()
    }

    /** The tag of the control that has the keyboard; null when none has. */
    private fun ComposeUiTest.focused(): String? =
        onAllNodes(isFocused(), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }

    /** The controls met on [STEPS] presses of Tab and as many of Shift+Tab: far more than the form has. */
    private fun ComposeUiTest.walk(): Set<String> {
        val met = mutableSetOf<String>()
        repeat(STEPS) {
            press(Key.Tab)
            focused()?.let { met += it }
        }
        repeat(STEPS) {
            pressShiftTab()
            focused()?.let { met += it }
        }
        return met
    }

    private fun assertStaysOffPage(met: Set<String>) =
        assertEquals(emptySet(), met intersect setOf(PAGE_FIRST, PAGE_LAST), "Tab reached the page; met: $met")

    // ---- Focus moves into the form ----------------------------------------------

    @Test
    fun `AC-44 a new task form takes the keyboard from the page into the title`() =
        runComposeUiTest {
            openOverPage(adding)

            assertEquals(TaskFormTags.TITLE, focused())
        }

    @Test
    fun `AC-44 an edit form takes the keyboard from the page`() =
        runComposeUiTest {
            openOverPage(editing)

            assertTrue(focused() !in setOf(PAGE_FIRST, PAGE_LAST), "the page kept the keyboard: ${focused()}")
            press(Key.Tab)
            val next = focused()
            assertTrue(next != null && next.startsWith(FORM_PREFIX), "the first Tab went to $next")
        }

    @Test
    fun `AC-44 the Edit question takes the keyboard from the page`() =
        runComposeUiTest {
            openOverPage(askingScope)

            assertTrue(focused() !in setOf(PAGE_FIRST, PAGE_LAST), "the page kept the keyboard: ${focused()}")
            press(Key.Tab)
            val next = focused()
            assertTrue(next != null && next.startsWith(FORM_PREFIX), "the first Tab went to $next")
        }

    @Test
    fun `AC-44 the form that follows the Edit question takes the keyboard too`() =
        runComposeUiTest {
            openOverPage(askingScope)

            state = editing
            waitForIdle()
            press(Key.Tab)

            val next = focused()
            assertTrue(next != null && next.startsWith(FORM_PREFIX), "the first Tab went to $next")
        }

    // ---- Tab stays in the form --------------------------------------------------

    @Test
    fun `AC-44 Tab in a new task form reaches its controls and not the page behind`() =
        runComposeUiTest {
            openOverPage(adding)

            val met = walk()

            assertStaysOffPage(met)
            val controls =
                setOf(TaskFormTags.TITLE, TaskFormTags.CLOSE, TaskFormTags.SAVE, TaskFormTags.MORE) +
                    TaskFormTags.ADD_TIME + DayChip.entries.map { TaskFormTags.day(it) }
            assertEquals(emptySet(), controls - met, "not reached with Tab; met: $met")
            // The five types are one group of choices, so Tab may stop at one of them only.
            assertTrue(TaskType.entries.any { TaskFormTags.type(it) in met }, "no type reached; met: $met")
        }

    @Test
    fun `AC-44 Tab in an edit form does not reach the page behind`() =
        runComposeUiTest {
            openOverPage(editing)

            val met = walk()

            assertStaysOffPage(met)
            assertTrue(TaskFormTags.TITLE in met && TaskFormTags.SAVE in met, "met: $met")
        }

    @Test
    fun `AC-44 Tab in the Edit question reaches both answers and not the page behind`() =
        runComposeUiTest {
            openOverPage(askingScope)

            val met = walk()

            assertStaysOffPage(met)
            val answers = setOf(TaskFormTags.ONLY_THIS_TIME, TaskFormTags.ALL_LATER_TIMES)
            assertEquals(emptySet(), answers - met, "not reached with Tab; met: $met")
        }

    @Test
    fun `AC-44 Tab in the unanchor question reaches both answers and not the page behind`() =
        runComposeUiTest {
            openOverPage(askingUnanchor)

            val met = walk()

            assertStaysOffPage(met)
            val answers = setOf(TaskFormTags.UNANCHOR_YES, TaskFormTags.UNANCHOR_NO)
            assertEquals(emptySet(), answers - met, "not reached with Tab; met: $met")
        }

    @Test
    fun `AC-44 Tab on the last control goes to the first`() =
        runComposeUiTest {
            openOverPage(adding)
            onNodeWithTag(TaskFormTags.SAVE).requestFocus()

            press(Key.Tab)

            assertEquals(TaskFormTags.CLOSE, focused())
        }

    @Test
    fun `AC-44 Shift and Tab on the first control goes to the last`() =
        runComposeUiTest {
            openOverPage(adding)
            onNodeWithTag(TaskFormTags.CLOSE).requestFocus()

            pressShiftTab()

            assertEquals(TaskFormTags.SAVE, focused())
        }

    @Test
    fun `AC-44 Tab in the Note field moves on and is not typed`() =
        runComposeUiTest {
            openOverPage(adding.copy(moreShown = true))
            onNodeWithTag(TaskFormTags.NOTE).requestFocus()
            assertEquals(TaskFormTags.NOTE, focused())

            press(Key.Tab)

            val next = focused()
            assertTrue(next != null && next != TaskFormTags.NOTE, "Tab went to $next")
            assertTrue(next.startsWith(FORM_PREFIX), "Tab went to $next")
            assertEquals(emptyList(), taps)
        }

    // ---- Escape -----------------------------------------------------------------

    @Test
    fun `AC-44 Escape closes a new task form once`() =
        runComposeUiTest {
            openOverPage(adding)

            press(Key.Escape)

            assertEquals(listOf("close"), taps)
            onNodeWithTag(TaskFormTags.TITLE).assertDoesNotExist()
        }

    @Test
    fun `AC-44 Escape closes an edit form as soon as it is open`() =
        runComposeUiTest {
            openOverPage(editing)

            press(Key.Escape)

            assertEquals(listOf("close"), taps)
        }

    @Test
    fun `AC-44 Escape closes the Edit question`() =
        runComposeUiTest {
            openOverPage(askingScope)

            press(Key.Escape)

            assertEquals(listOf("close"), taps)
        }

    @Test
    fun `AC-44 Escape closes the form from a control further down`() =
        runComposeUiTest {
            openOverPage(adding)
            repeat(3) { press(Key.Tab) }

            press(Key.Escape)

            assertEquals(listOf("close"), taps)
        }

    @Test
    fun `AC-44 Escape closes the form after a control was tapped`() =
        runComposeUiTest {
            openOverPage(editing)
            onNodeWithTag(TaskFormTags.day(DayChip.TOMORROW)).performClick()

            press(Key.Escape)

            assertEquals(listOf("chip TOMORROW", "close"), taps)
        }

    @Test
    fun `AC-44 Escape in the date picker does not close the form under it`() =
        runComposeUiTest {
            openOverPage(adding)
            onNodeWithTag(TaskFormTags.day(DayChip.PICK)).performClick()
            waitForIdle()

            onNode(isDialog()).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()

            assertEquals(emptyList(), taps)
            onNodeWithTag(TaskFormTags.TITLE).assertExists()
        }

    @Test
    fun `AC-44 Escape on the page does nothing while no form is open`() =
        runComposeUiTest {
            showPage()
            onNodeWithTag(PAGE_FIRST).requestFocus()

            press(Key.Escape)

            assertEquals(emptyList(), taps)
        }

    // ---- The page and touch work as before ---------------------------------------

    @Test
    fun `AC-44 after the form has closed Tab reaches the page again`() =
        runComposeUiTest {
            openOverPage(adding)
            onNodeWithTag(TaskFormTags.CLOSE).performClick()
            waitForIdle()

            assertEquals(setOf(PAGE_FIRST, PAGE_LAST), walk())
        }

    @Test
    fun `AC-44 a change in the form leaves the keyboard where it was`() =
        runComposeUiTest {
            openOverPage(adding)
            onNodeWithTag(TaskFormTags.SAVE).requestFocus()

            state = adding.copy(form = newForm.copy(title = "Vasketøj"), recentTitles = listOf("Vasketøj"))
            waitForIdle()

            assertEquals(TaskFormTags.SAVE, focused())
        }

    @Test
    fun `AC-44 a tapped title in an edit form can be typed in`() =
        runComposeUiTest {
            openOverPage(editing.copy(form = editing.form?.copy(title = "")))

            onNodeWithTag(TaskFormTags.TITLE).performClick()
            assertEquals(TaskFormTags.TITLE, focused())
            onNodeWithTag(TaskFormTags.TITLE).performTextInput("Vask")

            assertEquals(listOf("title Vask"), taps)
        }

    private companion object {
        const val PAGE_FIRST = "page-first"
        const val PAGE_LAST = "page-last"
        const val FORM_PREFIX = "task-form-"
        const val STEPS = 30
    }
}
