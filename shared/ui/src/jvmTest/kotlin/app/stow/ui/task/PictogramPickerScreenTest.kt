package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.sync.ShownPlan
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.pictogram.Pictogram
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.PictogramCategory
import app.stow.ui.pictogram.label
import app.stow.ui.pictogram.loadPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_pictogram
import app.stow.ui.resources.task_form_pictogram_clear
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-39 the "Billede" row and the pictogram picker of the add and edit sheet (spec 003 AC-52 "Under More, the add
 * and edit sheet has a Billede row that opens a picker of Mulberry pictograms. The picker can be searched by
 * Danish words and browsed by category. Picking one sets the task's pictogram, and Fjern billede clears it"; AC-43
 * screen reader labels), as Compose UI tests on the JVM target. The sheet stays stateless towards the flow: it
 * shows a `TaskFormState` and reports a pick or a clear as the whole form with `pictogram` changed through
 * `TaskFormActions.change`. Whether the picker is open, the search text and the chosen category are the picker's
 * own state; the picker loads the bundled set itself (`loadPictograms()`, see `PictogramCatalogueTest`).
 *
 * API assumed (names chosen here), in `TaskFormTags`:
 * - `PICTOGRAM`: the Billede row under More (not on "Only this time", since the pictogram belongs to the whole
 *   task); shows `task_form_pictogram` and, when the form has a pictogram the app knows, that pictogram's first
 *   Danish word (as text or screen reader label). Tapping it opens the picker.
 * - `PICTOGRAM_PICKER`: the open picker; `PICTOGRAM_SEARCH`: its search text field;
 *   `fun symbolCategory(category: PictogramCategory)`: a category choice showing the category's Danish name;
 *   `fun symbol(id: String)`: a pictogram to pick, labelled with its first Danish word for the screen reader (or
 *   showing it); `PICTOGRAM_CLEAR`: "Fjern billede" (`task_form_pictogram_clear`), shown when the form has a
 *   pictogram. Picking or clearing closes the picker. A search looks through every category.
 */
@OptIn(ExperimentalTestApi::class)
class PictogramPickerScreenTest {
    private val changes = mutableListOf<TaskForm>()

    private val recorder =
        object : TaskFormActions by noActions<TaskFormActions>() {
            override fun change(form: TaskForm) {
                changes += form
            }
        }

    private val catalogue: PictogramCatalogue by lazy { runBlocking { loadPictograms() } }

    private val teeth: Pictogram by lazy { assertNotNull(catalogue.byId("brush_teeth")) }

    /** The first food pictogram; nothing about teeth. */
    private val food: Pictogram by lazy { catalogue.inCategory(PictogramCategory.FOOD).first() }

    private val newForm: TaskForm =
        TaskForms.add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.show(
        form: TaskForm = newForm,
        moreShown: Boolean = true,
    ) {
        setContent { TaskFormScreen(TaskFormState(form = form, moreShown = moreShown), recorder) }
    }

    private fun ComposeUiTest.awaitTag(tag: String) {
        waitUntil(timeoutMillis = WAIT_MILLIS) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    /** What a node shows and what the screen reader reads for it. */
    private fun ComposeUiTest.words(tag: String): String {
        val node = onNodeWithTag(tag)
        return node.shownText() + " " + node.screenReaderLabel()
    }

    private fun ComposeUiTest.openPicker() {
        onNodeWithTag(TaskFormTags.PICTOGRAM).performScrollTo().performClick()
        awaitTag(TaskFormTags.PICTOGRAM_PICKER)
    }

    private fun ComposeUiTest.search(query: String) {
        onNodeWithTag(TaskFormTags.PICTOGRAM_SEARCH).performTextInput(query)
    }

    private fun ComposeUiTest.browse(category: PictogramCategory) {
        onNodeWithTag(TaskFormTags.symbolCategory(category)).performScrollTo().performClick()
    }

    @Test
    fun `AC-52 More shows a Billede row`() =
        runComposeUiTest {
            show()

            val row = words(TaskFormTags.PICTOGRAM)
            assertTrue(text(Res.string.task_form_pictogram) in row, row)
        }

    @Test
    fun `AC-52 the Billede row waits behind More`() =
        runComposeUiTest {
            show(moreShown = false)

            onNodeWithTag(TaskFormTags.PICTOGRAM).assertDoesNotExist()
        }

    @Test
    fun `AC-52 the edit sheet has the Billede row too`() =
        runComposeUiTest {
            show(newForm.copy(scope = FormScope.SERIES, title = "Børste tænder"))

            onNodeWithTag(TaskFormTags.PICTOGRAM).performScrollTo().assertExists()
        }

    @Test
    fun `AC-52 Only this time has no Billede row since the pictogram belongs to the whole task`() =
        runComposeUiTest {
            show(newForm.copy(scope = FormScope.ONCE, repeatDate = TODAY, title = "Børste tænder"))

            onNodeWithTag(TaskFormTags.PICTOGRAM).assertDoesNotExist()
        }

    @Test
    fun `AC-52 the picker is closed until the Billede row is tapped`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TaskFormTags.PICTOGRAM_PICKER).assertDoesNotExist()
        }

    @Test
    fun `AC-52 tapping the Billede row opens the picker`() =
        runComposeUiTest {
            show()

            openPicker()

            onNodeWithTag(TaskFormTags.PICTOGRAM_PICKER).assertExists()
            onNodeWithTag(TaskFormTags.PICTOGRAM_SEARCH).assertExists()
        }

    @Test
    fun `AC-52 the Billede row shows the chosen pictogram by its Danish word`() =
        runComposeUiTest {
            show(newForm.copy(pictogram = teeth.id))

            waitUntil(timeoutMillis = WAIT_MILLIS) { teeth.words.first() in words(TaskFormTags.PICTOGRAM) }
        }

    @Test
    fun `AC-52 a pictogram name the app does not know still shows the Billede row`() =
        runComposeUiTest {
            show(newForm.copy(pictogram = "not_in_the_set"))

            val row = words(TaskFormTags.PICTOGRAM)
            assertTrue(text(Res.string.task_form_pictogram) in row, row)
        }

    @Test
    fun `AC-52 searching a Danish word shows its pictogram`() =
        runComposeUiTest {
            show()
            openPicker()

            search("tænder")

            awaitTag(TaskFormTags.symbol(teeth.id))
        }

    @Test
    fun `AC-52 searching hides the pictograms that do not match`() =
        runComposeUiTest {
            show()
            openPicker()
            browse(PictogramCategory.FOOD)
            awaitTag(TaskFormTags.symbol(food.id))

            search("tænder")

            awaitTag(TaskFormTags.symbol(teeth.id))
            onNodeWithTag(TaskFormTags.symbol(food.id)).assertDoesNotExist()
        }

    @Test
    fun `AC-52 a search looks through every category`() =
        runComposeUiTest {
            show()
            openPicker()
            browse(PictogramCategory.FOOD)

            search("TÆNDER")

            awaitTag(TaskFormTags.symbol(teeth.id))
        }

    @Test
    fun `AC-52 the categories carry their Danish names`() =
        runComposeUiTest {
            show()
            openPicker()

            val chip = onNodeWithTag(TaskFormTags.symbolCategory(PictogramCategory.FOOD)).performScrollTo()
            val shown = chip.shownText() + " " + chip.screenReaderLabel()
            assertTrue(text(PictogramCategory.FOOD.label()) in shown, shown)
        }

    @Test
    fun `AC-52 browsing a category shows its pictograms and not the others`() =
        runComposeUiTest {
            show()
            openPicker()

            browse(PictogramCategory.FOOD)

            awaitTag(TaskFormTags.symbol(food.id))
            onNodeWithTag(TaskFormTags.symbol(teeth.id)).assertDoesNotExist()
        }

    @Test
    fun `AC-43 a pictogram in the picker is labelled with its Danish word`() =
        runComposeUiTest {
            show()
            openPicker()
            search("tænder")
            awaitTag(TaskFormTags.symbol(teeth.id))

            val label = words(TaskFormTags.symbol(teeth.id))
            assertTrue(teeth.words.first() in label, label)
        }

    @Test
    fun `AC-52 picking a pictogram sets it on the task`() =
        runComposeUiTest {
            show()
            openPicker()
            search("tænder")
            awaitTag(TaskFormTags.symbol(teeth.id))

            onNodeWithTag(TaskFormTags.symbol(teeth.id)).performClick()

            assertEquals(listOf(newForm.copy(pictogram = teeth.id)), changes)
        }

    @Test
    fun `AC-52 picking a pictogram closes the picker`() =
        runComposeUiTest {
            show()
            openPicker()
            search("tænder")
            awaitTag(TaskFormTags.symbol(teeth.id))

            onNodeWithTag(TaskFormTags.symbol(teeth.id)).performClick()

            onNodeWithTag(TaskFormTags.PICTOGRAM_PICKER).assertDoesNotExist()
        }

    @Test
    fun `AC-52 Fjern billede clears the pictogram of the task`() =
        runComposeUiTest {
            val form = newForm.copy(title = "Børste tænder", pictogram = teeth.id)
            show(form)
            openPicker()

            val clear = onNodeWithTag(TaskFormTags.PICTOGRAM_CLEAR).performScrollTo()
            assertTrue(text(Res.string.task_form_pictogram_clear) in words(TaskFormTags.PICTOGRAM_CLEAR))
            clear.performClick()

            assertEquals(listOf(form.copy(pictogram = null)), changes)
        }

    @Test
    fun `AC-52 Fjern billede clears a pictogram name the app does not know`() =
        runComposeUiTest {
            val form = newForm.copy(pictogram = "not_in_the_set")
            show(form)
            openPicker()

            onNodeWithTag(TaskFormTags.PICTOGRAM_CLEAR).performScrollTo().performClick()

            assertEquals(listOf(form.copy(pictogram = null)), changes)
        }

    private companion object {
        /** Upper bound for the picker to load the bundled set; not a sleep. */
        const val WAIT_MILLIS = 5_000L
    }
}
