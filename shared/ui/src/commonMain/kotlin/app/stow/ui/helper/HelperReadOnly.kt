package app.stow.ui.helper

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.stow.ui.task.MoveButton
import app.stow.ui.task.TickButton

/**
 * Whether the helper's pages are only looked at, by the user on their phone (slice 005 AC-12). Then the buttons below
 * are turned off, and [HelperFrame] is narrow and without its header.
 */
internal val LocalReadOnly: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/**
 * The buttons on the helper's pages that change something, or open what does. A new one must be one of these, so that
 * it is turned off for the user; a button that only shows something else is a plain one.
 */
@Composable
internal fun ChangeButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) = Button(onClick, modifier, enabled = !LocalReadOnly.current, content = content)

/** As [ChangeButton], outlined, with what is in it in [color]. */
@Composable
internal fun ChangeOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    content: @Composable RowScope.() -> Unit,
) = OutlinedButton(
    onClick,
    modifier,
    enabled = !LocalReadOnly.current,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    content = content,
)

/** As [ChangeButton]: the round tick on a task's card. */
@Composable
internal fun ChangeTick(
    title: String,
    isChecked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = TickButton(title, isChecked, onClick, modifier, enabled = !LocalReadOnly.current)

/** As [ChangeButton]: Move on a task's card. */
@Composable
internal fun ChangeMove(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = MoveButton(title, onClick, modifier, enabled = !LocalReadOnly.current)

/** As [ChangeButton], without a box. */
@Composable
internal fun ChangeTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) = TextButton(
    onClick,
    modifier,
    enabled = !LocalReadOnly.current,
    contentPadding = contentPadding,
    content = content,
)
