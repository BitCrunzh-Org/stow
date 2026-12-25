package app.stow.ui.task

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A question before something is done at once, with [about] and the [problem] below it (slice 003 AC-37a, slice 005
 * AC-48). [no], the way back, is the filled button and has the focus when it opens, so that pressing Enter once more
 * does nothing. [yes] is outlined, and in the error colour when it [deletes].
 */
@Composable
internal fun Question(
    words: String,
    tag: String,
    yes: Answer,
    no: Answer,
    isWide: Boolean,
    about: StringResource? = null,
    deletes: Boolean = false,
    problem: @Composable () -> Unit = {},
) {
    val wayBack = remember { FocusRequester() }
    val yesColor = if (deletes) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    OverPage(isWide, tag, no.onClick) {
        Text(words, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        about?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge) }
        problem()
        OutlinedButton(
            onClick = yes.onClick,
            modifier = Modifier.fillMaxWidth().testTag(yes.tag),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = yesColor),
        ) {
            Text(stringResource(yes.word))
        }
        Button(
            onClick = no.onClick,
            modifier = Modifier.fillMaxWidth().focusRequester(wayBack).testTag(no.tag),
        ) {
            Text(stringResource(no.word))
        }
        LaunchedEffect(Unit) { wayBack.requestFocusInView() }
    }
}
