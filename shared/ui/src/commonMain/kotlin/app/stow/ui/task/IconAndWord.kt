package app.stow.ui.task

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * What is in a button for something to do with a task (slice 005 AC-48): the [icon], tagged [iconTag], and beside it
 * the [word]. The icon has no name of its own, as the word says the same.
 */
@Composable
internal fun RowScope.IconAndWord(
    icon: DrawableResource,
    word: StringResource,
    iconTag: String,
) {
    Icon(painterResource(icon), null, Modifier.size(ButtonDefaults.IconSize).testTag(iconTag))
    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
    Text(stringResource(word))
}
