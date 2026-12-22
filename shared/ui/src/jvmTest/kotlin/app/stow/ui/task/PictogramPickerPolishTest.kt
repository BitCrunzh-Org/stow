package app.stow.ui.task

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.pictogram.Pictogram
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.PictogramCategory
import app.stow.ui.pictogram.loadPictograms
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-39 follow-up on the "Billede" picker (spec 003 AC-52 "The picker can be searched by Danish words and browsed
 * by category"), from the owner's screenshots on 2026-12-22:
 *
 * 1. Search and category are two ways of browsing, and the chips must not claim otherwise: while the search field
 *    has text, no category chip is shown as selected (the results come from every category). Tapping a category
 *    chip clears the search text and selects that chip. Clearing the search returns to the last chosen category.
 * 2. A pictogram's name under its picture is shown whole: it never breaks in the middle of a word (the owner saw
 *    "Morgenma/d" at phone width 393 dp). Checked for every name in the catalogue at a 393 dp wide picker with the
 *    default font scale: each line of the label's text layout ends at a word boundary, and no line is ellipsized.
 *
 * API assumed: the existing `TaskFormTags` (`PICTOGRAM`, `PICTOGRAM_PICKER`, `PICTOGRAM_SEARCH`,
 * `symbolCategory(category)`, `symbol(id)`); a chip's selection is exposed as `SemanticsProperties.Selected`
 * (Material3 `FilterChip`); the search field exposes `SemanticsProperties.EditableText`; the pictograms are in a
 * lazy list or grid keyed by pictogram id (`hasScrollToKeyAction`), and each `symbol(id)` node has the name as a
 * text node (with `GetTextLayoutResult`) among its descendants in the unmerged tree.
 */
@OptIn(ExperimentalTestApi::class)
class PictogramPickerPolishTest {
    private val actions = noActions<TaskFormActions>()

    private val catalogue: PictogramCatalogue by lazy { runBlocking { loadPictograms() } }

    private val teeth: Pictogram by lazy { assertNotNull(catalogue.byId("brush_teeth")) }

    /** A home pictogram that is not found by searching "tænder". */
    private val home: Pictogram by lazy {
        catalogue.inCategory(PictogramCategory.HOME).first { it !in catalogue.search(TEETH_QUERY) }
    }

    private val newForm: TaskForm =
        TaskForms.add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")

    private fun ComposeUiTest.show() {
        setContent { TaskFormScreen(TaskFormState(form = newForm, moreShown = true), actions) }
    }

    private fun ComposeUiTest.awaitTag(tag: String) {
        waitUntil(timeoutMillis = WAIT_MILLIS) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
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

    private fun ComposeUiTest.chip(category: PictogramCategory) = onNodeWithTag(TaskFormTags.symbolCategory(category))

    private fun ComposeUiTest.searchText(): String =
        onNodeWithTag(TaskFormTags.PICTOGRAM_SEARCH)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()

    // --- 1. search and category chips ---

    @Test
    fun `AC-52 while the search field has text no category chip is selected`() =
        runComposeUiTest {
            show()
            openPicker()
            browse(PictogramCategory.FOOD)
            chip(PictogramCategory.FOOD).assertIsSelected()

            search(TEETH_QUERY)

            awaitTag(TaskFormTags.symbol(teeth.id))
            PictogramCategory.entries.forEach { chip(it).assertIsNotSelected() }
        }

    @Test
    fun `AC-52 tapping a category chip while searching clears the search text`() =
        runComposeUiTest {
            show()
            openPicker()
            search(TEETH_QUERY)
            awaitTag(TaskFormTags.symbol(teeth.id))

            browse(PictogramCategory.HOME)

            assertEquals("", searchText())
        }

    @Test
    fun `AC-52 tapping a category chip while searching selects that chip`() =
        runComposeUiTest {
            show()
            openPicker()
            search(TEETH_QUERY)
            awaitTag(TaskFormTags.symbol(teeth.id))

            browse(PictogramCategory.HOME)

            chip(PictogramCategory.HOME).assertIsSelected()
            PictogramCategory.entries.filter { it != PictogramCategory.HOME }.forEach { chip(it).assertIsNotSelected() }
        }

    @Test
    fun `AC-52 tapping a category chip while searching shows that category instead of the results`() =
        runComposeUiTest {
            show()
            openPicker()
            search(TEETH_QUERY)
            awaitTag(TaskFormTags.symbol(teeth.id))

            browse(PictogramCategory.HOME)

            awaitTag(TaskFormTags.symbol(home.id))
            onNodeWithTag(TaskFormTags.symbol(teeth.id)).assertDoesNotExist()
        }

    @Test
    fun `AC-52 tapping the last chosen category chip while searching also clears the search`() =
        runComposeUiTest {
            show()
            openPicker()
            browse(PictogramCategory.HOME)
            search(TEETH_QUERY)
            awaitTag(TaskFormTags.symbol(teeth.id))

            browse(PictogramCategory.HOME)

            assertEquals("", searchText())
            chip(PictogramCategory.HOME).assertIsSelected()
            awaitTag(TaskFormTags.symbol(home.id))
            onNodeWithTag(TaskFormTags.symbol(teeth.id)).assertDoesNotExist()
        }

    @Test
    fun `AC-52 clearing the search returns to the last chosen category`() =
        runComposeUiTest {
            show()
            openPicker()
            browse(PictogramCategory.HOME)
            search(TEETH_QUERY)
            awaitTag(TaskFormTags.symbol(teeth.id))

            onNodeWithTag(TaskFormTags.PICTOGRAM_SEARCH).performTextClearance()

            chip(PictogramCategory.HOME).assertIsSelected()
            awaitTag(TaskFormTags.symbol(home.id))
            onNodeWithTag(TaskFormTags.symbol(teeth.id)).assertDoesNotExist()
        }

    // --- 2. names shown whole ---

    @Test
    fun `AC-52 no pictogram name breaks in the middle of a word at a 393 dp wide picker`() =
        runSkikoComposeUiTest(size = Size(PHONE_WIDTH_DP, PHONE_HEIGHT_DP), density = Density(1f, 1f)) {
            show()
            openPicker()
            val problems = mutableListOf<String>()
            var checked = 0

            PictogramCategory.entries.forEach { category ->
                // The category chips are the first item of the scrolled list: bring them back before tapping one.
                onNode(hasScrollToIndexAction()).performScrollToIndex(0)
                browse(category)
                catalogue.inCategory(category).forEach { pictogram ->
                    onNode(hasScrollToKeyAction()).performScrollToKey(pictogram.id)
                    awaitTag(TaskFormTags.symbol(pictogram.id))
                    val layouts = labelLayouts(pictogram)
                    if (layouts.isEmpty()) problems += "${pictogram.id}: no text layout under its picture"
                    layouts.forEach { layout ->
                        problems += wordBreaks(pictogram.id, layout)
                        checked++
                    }
                }
            }

            assertTrue(checked >= catalogue.all.size, "checked $checked labels of ${catalogue.all.size} pictograms")
            assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        }

    /** The text layouts of the name label(s) inside the pictogram's node. */
    private fun ComposeUiTest.labelLayouts(pictogram: Pictogram): List<TextLayoutResult> =
        onAllNodes(
            hasAnyAncestor(hasTestTag(TaskFormTags.symbol(pictogram.id))) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().mapNotNull { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config
                .getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(results)
            results.firstOrNull()
        }

    /** Every way the label is not shown whole: a line ending inside a word, or an ellipsis. */
    private fun wordBreaks(
        id: String,
        layout: TextLayoutResult,
    ): List<String> {
        val text = layout.layoutInput.text.text
        val found = mutableListOf<String>()
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) {
                found += "$id: \"$text\" breaks inside a word as \"${text.substring(0, end)}/${text.substring(end)}\""
            }
        }
        for (line in 0 until layout.lineCount) {
            if (layout.isLineEllipsized(line)) found += "$id: \"$text\" is ellipsized on line $line"
        }
        return found
    }

    private companion object {
        /** Upper bound for the picker to load the bundled set; not a sleep. */
        const val WAIT_MILLIS = 5_000L

        const val TEETH_QUERY = "tænder"

        /** The owner's phone, in dp (density 1 makes pixels equal dp). */
        const val PHONE_WIDTH_DP = 393f
        const val PHONE_HEIGHT_DP = 852f
    }
}
