package app.stow.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction

/** The text a node shows (merged with its children), for checks on words from resources. */
fun SemanticsNodeInteraction.shownText(): String =
    fetchSemanticsNode()
        .config
        .getOrNull(SemanticsProperties.Text)
        .orEmpty()
        .joinToString(" ") { it.text }

/** The screen reader label of a node (merged with its children), such as an icon button's. */
fun SemanticsNodeInteraction.screenReaderLabel(): String =
    fetchSemanticsNode()
        .config
        .getOrNull(SemanticsProperties.ContentDescription)
        .orEmpty()
        .joinToString(" ")
