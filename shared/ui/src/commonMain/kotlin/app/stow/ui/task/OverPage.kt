package app.stow.ui.task

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.ui.next.SCRIM_ALPHA

internal val SHEET_WIDTH = 560.dp

/**
 * A sheet tagged [tag] over the dimmed page, with the keyboard in it. Escape and a press on the dimmed page close
 * it, and [content] has a button that does too. The press does not when something is typed in it ([isTyped]), as that
 * would be gone.
 */
@Composable
internal fun OverPage(
    isWide: Boolean,
    tag: String,
    onClose: () -> Unit,
    isTyped: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    KeyboardStaysIn(onEscape = onClose) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                // Not a control: the close button says the same in words.
                .pointerInput(onClose, isTyped) { detectTapGestures { if (!isTyped) onClose() } },
        )
        Box(Modifier.fillMaxSize(), contentAlignment = if (isWide) Alignment.Center else Alignment.BottomCenter) {
            Surface(
                Modifier
                    .padding(top = 24.dp)
                    .widthIn(max = SHEET_WIDTH)
                    .fillMaxWidth()
                    .testTag(tag),
                shape = MaterialTheme.shapes.large,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
        }
    }
}

/** Asks for the focus in what has just opened, once it is laid out: before that it is not scrolled to. */
internal suspend fun FocusRequester.requestFocusInView() {
    withFrameNanos {}
    requestFocus()
}
