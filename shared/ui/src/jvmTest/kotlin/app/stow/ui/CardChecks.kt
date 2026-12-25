package app.stow.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.stow.ui.theme.StowTheme
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the tests of the task cards share (slice 003 AC-29a, slice 005 AC-49): one density pixel is one dp, and the
 * page is so high that nothing on it has to be scrolled to.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
internal object CardChecks {
    const val PHONE_WIDTH = 360f
    const val PAGE_HEIGHT = 3_000f
    const val LARGEST_FONT_SCALE = 2f

    /** The space between what can be pressed on a card, at least. */
    private const val APART = 8f
    private const val LEAST_PRESSED = 48

    /** Pixels a place may be off by rounding. */
    private const val ROUNDING = 1f

    /** How much a part of two colours must differ, at least, for one to be seen on the other. */
    private const val SAME_COLOUR = 0.015f

    /** Shows [content] on a phone 360 dp wide, on the app's own background. */
    fun onPhone(
        fontScale: Float = 1f,
        theme: SystemTheme = SystemTheme.Light,
        content: @Composable () -> Unit,
        test: ComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(Size(PHONE_WIDTH, PAGE_HEIGHT), Density(1f, fontScale)) {
        setContent {
            CompositionLocalProvider(LocalSystemTheme provides theme) {
                StowTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } }
            }
        }
        waitForIdle()
        test()
    }

    fun ComposeUiTest.node(tag: String): SemanticsNode = onNodeWithTag(tag).fetchSemanticsNode()

    /**
     * Each of [tags], from the top down, is on a card of its own: most of it has another colour than the page beside
     * the cards, which also shows between one card and the next. The page is what is at [behind], or else at the
     * edge of the screen.
     */
    fun ComposeUiTest.assertOnCards(
        tags: List<String>,
        behind: (firstCard: Rect) -> Offset = { Offset(2f, it.center.y) },
    ) {
        assertTrue(tags.size > 1, "one card alone shows no gap")
        val image = onRoot().captureToImage()
        val places = tags.map { node(it).boundsInRoot }
        val page = image.at(behind(places.first()))
        tags.zip(places).forEach { (tag, place) ->
            val card = image.mostOf(place)
            assertTrue(!card.isLike(page), "$tag is $card on a page of $page")
        }
        tags.zip(places).zipWithNext().forEach { (one, next) ->
            val (above, below) = one.second to next.second
            assertTrue(below.top > above.bottom, "${next.first} at $below is not below ${one.first} at $above")
            val between = (above.bottom.toInt() until below.top.toInt()).map { Offset(above.center.x, it.toFloat()) }
            val isApart = between.any { image.at(it).isLike(page) }
            assertTrue(isApart, "${one.first} at $above and ${next.first} at $below are one card")
        }
    }

    private fun ImageBitmap.at(place: Offset): Color = mostOf(Rect(place, Size(1f, 1f)))

    /** The colour most of [place] has. */
    private fun ImageBitmap.mostOf(place: Rect): Color {
        val (wide, high) = place.width.toInt() to place.height.toInt()
        val pixels = IntArray(wide * high)
        readPixels(pixels, place.left.toInt(), place.top.toInt(), wide, high)
        val counted = pixels.toList().groupingBy { it }.eachCount()
        return Color(counted.maxBy { it.value }.key)
    }

    private fun Color.isLike(other: Color): Boolean {
        val differences = listOf(red - other.red, green - other.green, blue - other.blue)
        return differences.all { abs(it) < SAME_COLOUR }
    }

    /** Each of the controls [tags] has 48 by 48 dp to press, and they stand apart. */
    fun ComposeUiTest.assertEasyToHit(vararg tags: String) {
        tags.forEach {
            val room = node(it).layoutInfo
            assertTrue(room.width >= LEAST_PRESSED && room.height >= LEAST_PRESSED, "$it: ${room.width}x${room.height}")
        }
        tags.toList().pairs().forEach { (one, other) ->
            val (first, second) = node(one).touchBoundsInRoot to node(other).touchBoundsInRoot
            val isApart = !first.inflate(APART - ROUNDING).overlaps(second)
            assertTrue(isApart, "$one at $first is too near $other at $second")
        }
    }

    /**
     * The title [title] on the card [card] can be read: no word goes on on the next line, nor does it end in "…", and
     * no text of the card or control of [controls] lies on another. Also at 200 percent, for a title of short words.
     */
    fun ComposeUiTest.assertReadable(
        card: String,
        title: String,
        controls: List<String>,
    ) {
        val inCard = hasAnyAncestor(hasTestTag(card))
        val shown = onAllNodes(hasText(title) and inCard, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(1, shown.size, "\"$title\" on $card")
        val layout = shown.single().layout()
        assertEquals(emptyList(), layout.brokenWords(), "$card is ${shown.single().size.width} wide for \"$title\"")
        assertTrue(!layout.isLineEllipsized(layout.lineCount - 1), "\"$title\" is shortened")

        val pressed = controls.map { it to node(it).boundsInRoot }
        val whole = node(card).boundsInRoot.inflate(ROUNDING)
        pressed.forEach { (tag, at) ->
            assertTrue(at.right <= PHONE_WIDTH && whole.overlaps(at), "$tag at $at is not on $card at $whole")
        }
        val isOwnText = controls.fold(inCard) { own, tag -> own and !hasAnyAncestor(hasTestTag(tag)) }
        val texts = onAllNodes(isText and isOwnText, useUnmergedTree = true).fetchSemanticsNodes()
        val all = pressed + texts.map { "\"${it.layout().layoutInput.text}\"" to it.boundsInRoot }
        all.pairs().forEach { (one, other) ->
            val both = one.second.intersect(other.second)
            val isOnTop = both.width > ROUNDING && both.height > ROUNDING
            assertTrue(!isOnTop, "${one.first} at ${one.second} and ${other.first} at ${other.second} on $card")
        }
    }

    private val isText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)

    private fun SemanticsNode.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.first()
    }

    private fun TextLayoutResult.brokenWords(): List<String> {
        val text = layoutInput.text.text
        return (0 until lineCount - 1)
            .map { getLineEnd(it) }
            .filter { it in 1 until text.length && !text[it - 1].isWhitespace() && !text[it].isWhitespace() }
            .map { end -> text.take(end).takeLastWhile { !it.isWhitespace() } + "-" }
    }

    private fun <T> List<T>.pairs(): List<Pair<T, T>> = flatMapIndexed { i, one -> drop(i + 1).map { one to it } }
}
