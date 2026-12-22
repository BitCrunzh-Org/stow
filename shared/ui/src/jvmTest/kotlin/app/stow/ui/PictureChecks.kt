package app.stow.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.loadPictograms
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks shared by the T-27c "Vis ikoner" screen tests (spec 003 AC-35 "Icons"). */
object PictureChecks {
    /** How long a screen may take to load the bundled pictograms before its picture shows. */
    const val WAIT_MILLIS = 5_000L

    /** The bundled pictogram set, for the Danish words a picture must not read out. */
    val catalogue: PictogramCatalogue by lazy { runBlocking { loadPictograms() } }

    /** Waits until exactly one node (unmerged tree) carries [tag]; fails after [WAIT_MILLIS]. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.waitForOne(tag: String) {
        waitUntil(timeoutMillis = WAIT_MILLIS) {
            onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
    }

    /** The number of nodes (unmerged tree) that carry [tag], once the screen is idle. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.countTag(tag: String): Int {
        waitForIdle()
        return onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
    }

    /** Asserts the node is decorative: no screen reader label and no text of its own. */
    fun SemanticsNodeInteraction.assertDecorative() {
        val config = fetchSemanticsNode().config
        val label = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val text = config.getOrNull(SemanticsProperties.Text).orEmpty()
        assertTrue(label.isEmpty(), "the picture is read out as $label")
        assertTrue(text.isEmpty(), "the picture has text $text")
    }

    /**
     * Asserts that no node in [scope], in the merged or the unmerged tree, reads out a Danish word of pictogram [id]
     * (null for none) or any of [alsoNot] (such as the type's name), so the screen reader only reads the title.
     */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.assertNothingReads(
        id: String?,
        scope: SemanticsMatcher,
        alsoNot: List<String> = emptyList(),
    ) {
        waitForIdle()
        val words = id?.let { catalogue.byId(it)?.words }.orEmpty() + alsoNot
        assertTrue(words.isNotEmpty(), "no words to look for")
        words.forEach { word ->
            val reads = hasContentDescription(word, substring = true, ignoreCase = true) and scope
            listOf(false, true).forEach { unmerged ->
                val count = onAllNodes(reads, useUnmergedTree = unmerged).fetchSemanticsNodes().size
                assertEquals(0, count, "the screen reader reads \"$word\" (unmerged tree: $unmerged)")
            }
        }
    }
}
