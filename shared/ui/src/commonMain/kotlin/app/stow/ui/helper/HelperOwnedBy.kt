package app.stow.ui.helper

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The endings after which Danish writes the genitive with an apostrophe alone. */
private const val S_SOUNDS = "sxz"

/** That something is [nickname]'s, in [words] or, when the name ends in an s sound, in [afterS]. */
@Composable
internal fun ownedBy(
    nickname: String,
    words: StringResource,
    afterS: StringResource,
): String = stringResource(if (nickname.endsInS()) afterS else words, nickname)

/** Whether the name ends in an s sound. */
internal fun String.endsInS(): Boolean = lastOrNull()?.lowercaseChar()?.let { it in S_SOUNDS } == true
