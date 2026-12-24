package app.stow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TaskForms
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.settings.PauseDialog
import app.stow.ui.task.DateDialog
import app.stow.ui.task.TaskFormActions
import app.stow.ui.task.TaskFormScreen
import app.stow.ui.task.TaskFormState
import app.stow.ui.task.TaskFormTags
import app.stow.ui.task.TimeDialog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-1a dialogs and the keyboard on the web (spec 005 AC-44; `spike.md` finding 1). Compose shows a dialog as a page
 * of its own, so what the web app puts around the page to follow the focus does not reach into it.
 *
 * API (name chosen here): `val LocalDialogModifier: ProvidableCompositionLocal<Modifier>` in `app.stow.ui`, by
 * default the empty `Modifier`. Every dialog has it around all its controls, as `modifier` or on its outermost
 * layout. A modifier and not a wrapper, as `AlertDialog` takes its title, text and buttons apart.
 */
@OptIn(ExperimentalTestApi::class)
class DialogModifierTest {
    private val aroundKey = SemanticsPropertyKey<Boolean>("AroundDialog")
    private val hasAround = SemanticsMatcher.keyIsDefined(aroundKey)
    private val isControl = hasClickAction() or hasSetTextAction()

    private fun ComposeUiTest.show(content: @Composable () -> Unit) =
        setContent {
            CompositionLocalProvider(LocalDialogModifier provides Modifier.semantics { set(aroundKey, true) }) {
                content()
            }
        }

    /** At least [atLeast] controls are in the open dialog, and the modifier is around every one. */
    private fun ComposeUiTest.assertAroundAllControls(atLeast: Int) {
        fun count(matcher: SemanticsMatcher) = onAllNodes(matcher).fetchSemanticsNodes().size
        val inDialog = isControl and hasAnyAncestor(isDialog())

        assertTrue(count(inDialog) >= atLeast, "only ${count(inDialog)} controls in the dialog")
        assertEquals(count(inDialog), count(inDialog and hasAnyAncestor(hasAround)), "controls with it around them")
    }

    @Test
    fun `AC-44 the web app can follow the focus in the date picker`() =
        runComposeUiTest {
            show { DateDialog(start = null, onPick = {}, onCancel = {}) }

            assertAroundAllControls(atLeast = 10)
        }

    @Test
    fun `AC-44 the web app can follow the focus in the time picker`() =
        runComposeUiTest {
            show { TimeDialog(start = null, onPick = {}, onCancel = {}) }

            assertAroundAllControls(atLeast = 4)
        }

    @Test
    fun `AC-44 the web app can follow the focus in the pause picker`() =
        runComposeUiTest {
            show { PauseDialog(onPick = { _, _ -> }, onCancel = {}) }

            assertAroundAllControls(atLeast = 10)
        }

    @Test
    fun `AC-44 the web app can follow the focus in the pictogram picker`() =
        runComposeUiTest {
            val noPlan = ShownPlan(emptyList(), emptyList(), emptyList(), null)
            val form = TaskForms.add(noPlan, at(15, 0), "task-new-1")
            show { TaskFormScreen(TaskFormState(form = form, moreShown = true), noActions<TaskFormActions>()) }

            onNodeWithTag(TaskFormTags.PICTOGRAM).performScrollTo().performClick()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodesWithTag(TaskFormTags.PICTOGRAM_PICKER).fetchSemanticsNodes().isNotEmpty()
            }

            assertAroundAllControls(atLeast = 3)
        }

    // ---- A new dialog cannot forget it ------------------------------------------------

    /** Compose's own calls that open something over the page as a page of its own. */
    private val opens =
        Regex("""(?<![\w.])((Basic)?(Alert|DatePicker|TimePicker)?Dialog|Popup|ModalBottomSheet)\s*[({]""")

    private fun forgets(source: String): Boolean {
        val code = source.replace(Regex("""/\*[\s\S]*?\*/|//[^\n]*"""), " ")
        return opens.findAll(code).count() > Regex("""\bLocalDialogModifier\.current\b""").findAll(code).count()
    }

    @Test
    fun `AC-44 every dialog in shared ui has the modifier`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared").isDirectory }
        val main = File(root, "shared/ui/src/commonMain/kotlin")
        val sources = main.walkTopDown().filter { it.extension == "kt" }.toList()

        val withDialogs = sources.filter { opens.containsMatchIn(it.readText()) }
        assertTrue(withDialogs.size >= 4, "the scan finds only $withDialogs")
        assertEquals(emptyList(), withDialogs.filter { forgets(it.readText()) }.map { it.name })
    }

    @Test
    fun `AC-44 the scan tells a dialog with the modifier from one without`() {
        assertTrue(forgets("Dialog(onDismissRequest = onClose) { Text(a) }"))
        assertTrue(!forgets("AlertDialog(onCancel, modifier = LocalDialogModifier.current)"))
        assertTrue(!forgets("internal fun DateDialog(\n// Dialog(\nTimeDialog(start)"))
    }
}
