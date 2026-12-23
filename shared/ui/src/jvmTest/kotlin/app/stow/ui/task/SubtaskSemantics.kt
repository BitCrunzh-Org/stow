package app.stow.ui.task

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText

/**
 * What a screen reader reads for a node (spec 006 AC-14): its text, its label and its state description
 * together, so a test does not pin which of the three carries the words.
 */
fun SemanticsNodeInteraction.spoken(): String {
    val state =
        fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)
            .orEmpty()
    return listOf(shownText(), screenReaderLabel(), state).filter { it.isNotBlank() }.joinToString(" ")
}

/** The share a progress bar shows (0 to 1), or null when the node is no determinate progress bar. */
fun SemanticsNodeInteraction.progressShown(): Float? =
    fetchSemanticsNode()
        .config
        .getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        ?.current
