package app.stow.ui.helpers

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.helper.HelpersResponse
import app.stow.ui.helper.choose
import app.stow.ui.helper.says
import app.stow.ui.shownText
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals

/** Kim's phone in Copenhagen with the Helpers page open, for the tests of what Kim can see about their helper. */
@OptIn(ExperimentalTestApi::class)
abstract class HelperListsPage {
    private val phoneZone = TimeZone.getDefault()
    internal val server = HelpersPageServer()

    @BeforeTest
    fun inCopenhagen() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Copenhagen"))

    @AfterTest
    fun backHome() = TimeZone.setDefault(phoneZone)

    internal fun page(
        overview: HelpersResponse,
        isSmall: Boolean = false,
        test: HelpersPagePhone.() -> Unit,
    ) = runComposeUiTest {
        server.overview = overview
        val phone = HelpersPagePhone(this, server)
        try {
            phone.open(isSmall)
            phone.await(if (overview.helper == null) HelpersTags.INVITE else HelpersTags.HELPER)
            phone.test()
        } finally {
            phone.close()
        }
    }

    /** Opens the page of the row tagged [row], and waits until it shows [first]. */
    internal fun HelpersPagePhone.openList(
        row: String,
        first: String,
    ) {
        await(row)
        ui.choose(row)
        await(first)
    }

    /** The headings from the page's own on, below that of the settings. */
    internal fun HelpersPagePhone.headings(): List<String> {
        val nodes = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        return nodes.map { it.says().trim() }.drop(1)
    }

    /** What the entry says when it is read as one. */
    internal fun HelpersPagePhone.entry(tag: String): String = ui.onNodeWithTag(tag).shownText()

    internal fun HelpersPagePhone.assertControlsHaveWords() {
        val controls = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertEquals(emptyList(), controls.filter { it.says().isBlank() }.map { it.config })
    }
}
