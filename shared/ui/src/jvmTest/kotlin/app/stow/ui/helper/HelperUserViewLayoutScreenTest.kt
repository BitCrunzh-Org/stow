package app.stow.ui.helper

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.formOccurrenceId
import app.stow.client.helpers.SeenByHelperState
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.CardChecks.LARGEST_FONT_SCALE
import app.stow.ui.CardChecks.node
import app.stow.ui.helper.HelperScreenFixtures.COPENHAGEN
import app.stow.ui.helper.HelperScreenFixtures.THURSDAY
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.helpers.ALL_PERMISSIONS
import app.stow.ui.helpers.SEEN_PLAN
import app.stow.ui.helpers.SeenByHelperActions
import app.stow.ui.helpers.SeenByHelperPage
import app.stow.ui.helpers.bo
import app.stow.ui.next.NextTags
import app.stow.ui.theme.StowTheme
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekTags
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Slice 005 T-31 (AC-25a, with AC-12, AC-25, AC-43 and AC-44): "Brugerens visning" as on a phone or a tablet. One
 * density pixel is one dp. What the views show is in [HelperUserViewScreenTest], and that the choice is named, reached
 * and 48 dp high in [HelperControlsTest], which has the area on a wide page too.
 *
 * API (names chosen here), package `app.stow.ui.helper`:
 * - `internal enum class ViewLayout { PHONE, TABLET }`, and `UserViewChoices.layout: ViewLayout = ViewLayout.PHONE`.
 * - [HelperTags] gains `layout(layout: ViewLayout)`, the two choices, and `VIEW_FRAME`, the frame with its edge.
 * - Danish strings: `helper_view_layout` ("Vis som"), `helper_view_phone` ("Telefon"), `helper_view_tablet`
 *   ("Tablet").
 *
 * Readings:
 * - The room is what the page has between its margins. More than 400 dp there gives the choice; the tablet then takes
 *   the room there is, up to 800 dp. The edge is part of these widths.
 * - The words, the choice of view and "Vis som" are above the frame; the user's screen alone is in it.
 * - The choice looks and is told as that of the view: the same role, and heavier words for the chosen one.
 * - On the user's own phone, "Se hvad Bo ser" follows the same rule: on most phones there is no choice, and on a wide
 *   one it can be used, as it changes nothing.
 */
@OptIn(ExperimentalTestApi::class)
class HelperUserViewLayoutScreenTest {
    private val phone = HelperTags.layout(ViewLayout.PHONE)
    private val tablet = HelperTags.layout(ViewLayout.TABLET)
    private val tidyId = formOccurrenceId(tidy.id, TODAY)

    /** A row of each view, which is as wide as the view lets it be; in Next there is only the title. */
    private val inViews =
        mapOf(
            AppViewDto.NEXT to NextTags.TITLE,
            AppViewDto.TODAY to TodayTags.row(tidyId),
            AppViewDto.WEEK to WeekTags.task(tidyId),
        )

    private fun onPage(
        width: Int,
        fontScale: Float = 1f,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = runSkikoComposeUiTest(Size(width.toFloat(), HEIGHT), Density(1f, fontScale)) {
        val page = HelperPage(this, DpSize(width.dp, HEIGHT.dp)).open(HelperArea.USER_VIEW)
        test(page)
    }

    /** The page on a phone of the user, [width] wide. */
    private fun onTheUsersPhone(
        width: Int,
        test: ComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(Size(width.toFloat(), HEIGHT), Density(1f)) {
        val helper = checkNotNull(bo(ALL_PERMISSIONS).helper)
        val state = SeenByHelperState.Shown(SEEN_PLAN)
        val now = HelperScreenFixtures.at(hour = 9)
        setContent {
            StowTheme { SeenByHelperPage(state, helper, "Sara", now, COPENHAGEN, noActions<SeenByHelperActions>()) }
        }
        choose(HelperTags.area(HelperArea.USER_VIEW))
        test()
    }

    private fun ComposeUiTest.frameWidth() = node(HelperTags.VIEW_FRAME).size.width

    private fun SemanticsNode.place() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun ComposeUiTest.assertChosen(layout: ViewLayout) {
        val (chosen, other) = if (layout == ViewLayout.PHONE) phone to tablet else tablet to phone
        onNodeWithTag(chosen).assertIsSelected()
        onNodeWithTag(other).assertIsNotSelected()
    }

    // ---- The choice --------------------------------------------------------------------

    @Test
    fun `AC-25a the user's screen shows as on a phone and can be shown as on a tablet`() =
        onPage(width = 1200) { page ->
            assertChosen(ViewLayout.PHONE)
            assertEquals(400, frameWidth())
            choose(tablet)
            assertChosen(ViewLayout.TABLET)
            assertEquals(800, frameWidth())
            choose(phone)
            assertChosen(ViewLayout.PHONE)
            assertEquals(400, frameWidth())
            assertEquals(emptyList(), page.sent)
        }

    @Test
    fun `AC-25a AC-43 AC-44 the choice says what it is about and which is chosen without colour`() =
        onPage(width = 1200) {
            assertEquals(listOf("Telefon", "Tablet"), listOf(phone, tablet).map { says(it).trim() })
            assertTrue("Vis som" in pageSays())
            val group = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)
            listOf(phone, tablet).forEach {
                assertEquals(Role.Tab, node(it).config.getOrNull(SemanticsProperties.Role), it)
                val inGroup = hasTestTag(it) and hasAnyAncestor(group)
                assertEquals(1, onAllNodes(inGroup, useUnmergedTree = true).fetchSemanticsNodes().size, it)
            }

            fun weights() =
                listOf(phone, tablet).map {
                    textsIn(it)
                        .single()
                        .layoutInput.style.fontWeight
                }
            val (chosen, other) = weights()
            assertNotEquals(chosen, other)
            choose(tablet)
            assertEquals(listOf(other, chosen), weights())
        }

    @Test
    fun `AC-25a the choice lasts for all views and when another area has been open`() =
        onPage(width = 1200) {
            choose(tablet)
            AppViewDto.entries.forEach {
                choose(HelperTags.view(it))
                assertEquals(800, frameWidth(), "$it")
            }
            choose(WeekTags.dayHeading(THURSDAY))
            assertEquals(800, frameWidth())
            choose(WeekTags.DAY_BACK)

            choose(HelperTags.area(HelperArea.PLAN))
            choose(HelperTags.area(HelperArea.USER_VIEW))
            assertChosen(ViewLayout.TABLET)
            assertEquals(800, frameWidth())
            assertTrue(isShown(WeekTags.dayHeading(THURSDAY)), "the view is as it was too")
        }

    // ---- The room ----------------------------------------------------------------------

    @Test
    fun `AC-25a a tablet that does not quite fit takes the room there is`() =
        // The first two are below the areas and the last beside them.
        mapOf(440 to 400, 700 to 640, 1000 to 680).forEach { (width, least) ->
            onPage(width) {
                assertEquals(400, frameWidth(), "a phone fits on $width")
                choose(tablet)
                val frame = node(HelperTags.VIEW_FRAME).place()
                assertTrue(frame.width > least && frame.width < 800, "$frame on $width")
                assertTrue(frame.left >= 0 && frame.right <= width, "$frame on $width")
            }
        }

    @Test
    fun `AC-25a without room for more than a phone there is no choice and the frame is as wide as the page`() =
        listOf(320, 360, 432).forEach { width ->
            onPage(width) {
                listOf(phone, tablet).forEach { assertFalse(isShown(it), "$it on $width") }
                assertFalse("Vis som" in pageSays())
                val frame = node(HelperTags.VIEW_FRAME).place()
                val around = 2 * MARGIN + ROUNDING
                assertTrue(frame.width >= width - around && frame.right <= width, "$frame on $width")
            }
        }

    // ---- What is in the frame ----------------------------------------------------------

    @Test
    fun `AC-25 AC-25a the user's screens are laid out for the width of the frame`() =
        onPage(width = 1200) {
            ViewLayout.entries.forEach { layout ->
                choose(HelperTags.layout(layout))
                inViews.forEach { (view, tag) ->
                    choose(HelperTags.view(view))
                    val frame = node(HelperTags.VIEW_FRAME).place()
                    val row = node(tag).place()
                    val where = "$view, $layout: $row in $frame"
                    assertTrue(row.left >= frame.left && row.right <= frame.right, where)
                    if (view != AppViewDto.NEXT) assertTrue(row.width >= frame.width - 2 * MOST_BESIDE, where)
                }
            }
        }

    @Test
    fun `AC-25a only the user's screen is in the frame`() =
        onPage(width = 1200) {
            val frame = node(HelperTags.VIEW_FRAME).place()
            val above = AppViewDto.entries.map { HelperTags.view(it) } + phone + tablet + HelperTags.VIEW_ABOUT
            above.forEach { assertTrue(node(it).place().bottom <= frame.top, it) }
        }

    @Test
    fun `AC-25a the frame has an edge that can be seen on both sides`() =
        onPage(width = 1200) {
            ViewLayout.entries.forEach { layout ->
                choose(HelperTags.layout(layout))
                val frame = node(HelperTags.VIEW_FRAME).boundsInRoot
                val image = onRoot().captureToImage()
                listOf(frame.left, frame.right).forEach { side ->
                    val across = IntArray(2 * EDGE)
                    image.readPixels(across, side.toInt() - EDGE, frame.center.y.toInt(), 2 * EDGE, 1)
                    assertTrue(across.distinct().size > 1, "$layout: nothing to see at $side")
                }
            }
        }

    // ---- Large text --------------------------------------------------------------------

    private fun ComposeUiTest.textsIn(tag: String): List<TextLayoutResult> =
        textNodesIn(tag).map { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config
                .getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(results)
            results.first()
        }

    private fun ComposeUiTest.textNodesIn(tag: String): List<SemanticsNode> {
        val isText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val inside = hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))
        return onAllNodes(isText and inside, useUnmergedTree = true).fetchSemanticsNodes()
    }

    @Test
    fun `AC-25a AC-43 the choice and the frame hold at 200 percent`() =
        listOf(440, 1200).forEach { width ->
            onPage(width, LARGEST_FONT_SCALE) {
                val choices = listOf(phone, tablet).map { node(it).place() }
                choices.forEach { assertTrue(it.left >= 0 && it.right <= width, "$it on $width") }
                assertFalse(choices[0].overlaps(choices[1]), "$choices")
                listOf(phone, tablet).flatMap { textsIn(it) }.forEach {
                    assertEquals(1, it.lineCount, "\"${it.layoutInput.text}\"")
                    val isWhole = it.getLineRight(0) - it.getLineLeft(0) <= it.size.width + LINE_ROUNDING
                    assertTrue(isWhole && !it.isLineEllipsized(0), "\"${it.layoutInput.text}\"")
                }
                ViewLayout.entries.forEach { layout ->
                    choose(HelperTags.layout(layout))
                    AppViewDto.entries.forEach { view ->
                        choose(HelperTags.view(view))
                        val frame = node(HelperTags.VIEW_FRAME).place()
                        if (layout == ViewLayout.PHONE) assertEquals(400f, frame.width)
                        val texts = textNodesIn(HelperTags.VIEW_FRAME).map { it.place() }
                        assertTrue(texts.isNotEmpty())
                        val outside = texts.filter { it.left < frame.left || it.right > frame.right + ROUNDING }
                        assertEquals(emptyList(), outside, "$view, $layout on $width in $frame")
                    }
                }
            }
        }

    // ---- "Se hvad Bo ser" --------------------------------------------------------------

    @Test
    fun `AC-12 AC-25a on the user's own phone there is no choice and the frame is as wide as the page`() =
        onTheUsersPhone(width = 360) {
            assertFalse(isShown(phone))
            assertTrue(frameWidth() >= 360 - 2 * MARGIN - ROUNDING, "${frameWidth()}")
            inViews.forEach { (view, tag) ->
                choose(HelperTags.view(view))
                assertTrue(isShown(tag), "$view")
            }
        }

    @Test
    fun `AC-12 AC-25a on a wide phone of the user the choice works as it changes nothing`() =
        onTheUsersPhone(width = 1000) {
            assertEquals(400, frameWidth())
            choose(tablet)
            assertChosen(ViewLayout.TABLET)
            assertEquals(800, frameWidth())
        }

    private companion object {
        const val HEIGHT = 900f

        /** Of a page, on each side, at most. */
        const val MARGIN = 16

        /** What the user's screens have beside a card, on each side, at most. */
        const val MOST_BESIDE = 24
        const val ROUNDING = 1

        /** A line alone can say 2 px more on the JVM. */
        const val LINE_ROUNDING = 2

        /** How far from the frame its edge is looked for. */
        const val EDGE = 4
    }
}
