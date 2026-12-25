package app.stow.ui.task

import org.jetbrains.compose.resources.StringResource

/** An answer in a [Question]: its [word] and what it does. */
internal class Answer(
    val word: StringResource,
    val tag: String,
    val onClick: () -> Unit,
)
