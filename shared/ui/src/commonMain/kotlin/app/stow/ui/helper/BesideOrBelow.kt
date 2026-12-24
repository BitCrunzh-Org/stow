package app.stow.ui.helper

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val GAP_BELOW = 4.dp

/**
 * [content] with [end] at the end of the same line, or below it when the longest word of [content] would not fit beside
 * [end] at the current font size (slice 005 AC-43). Each item of [end] is on a line of its own. Screen readers get
 * [content] first either way.
 */
@Composable
internal fun BesideOrBelow(
    end: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    gap: Dp = 14.dp,
    content: @Composable () -> Unit,
) {
    Layout(contents = listOf(content, end), modifier) { (main, atEnd), constraints ->
        val width = constraints.maxWidth
        val endWidth = atEnd.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val taken = if (atEnd.isEmpty()) 0 else endWidth + gap.roundToPx()
        val isBeside = atEnd.isEmpty() || main.all { it.minIntrinsicWidth(Constraints.Infinity) <= width - taken }

        val mainWidth = if (isBeside) width - taken else width
        val above = main.map { it.measure(Constraints(minWidth = mainWidth, maxWidth = mainWidth)) }
        val ends = atEnd.map { it.measure(Constraints(maxWidth = if (isBeside) endWidth else width)) }
        val mainHeight = above.sumOf { it.height }
        val endHeight = ends.sumOf { it.height }
        val height = if (isBeside) maxOf(mainHeight, endHeight) else mainHeight + GAP_BELOW.roundToPx() + endHeight

        layout(width, height) {
            var y = if (isBeside) Alignment.CenterVertically.align(mainHeight, height) else 0
            above.forEach {
                it.placeRelative(0, y)
                y += it.height
            }
            y = if (isBeside) Alignment.CenterVertically.align(endHeight, height) else height - endHeight
            ends.forEach {
                it.placeRelative(if (isBeside) width - it.width else 0, y)
                y += it.height
            }
        }
    }
}
