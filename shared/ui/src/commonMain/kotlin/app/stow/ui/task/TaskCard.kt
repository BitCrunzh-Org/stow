package app.stow.ui.task

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_move
import app.stow.ui.resources.task_move_name
import app.stow.ui.resources.task_unmark_name
import app.stow.ui.resources.today_mark_done
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The corners of a task's card. */
internal val CARD_SHAPE = RoundedCornerShape(12.dp)

/** The space between one card and the next. */
internal val CARD_GAP = 8.dp

private const val CARD_TINT = 0.4f
private const val QUIET_CARD_TINT = 0.18f
private const val TURNED_OFF_ALPHA = 0.38f

/** The card a task that can be opened sits on (slice 003 AC-29a, slice 005 AC-49). */
@Composable
internal fun Modifier.taskCard(): Modifier =
    clip(CARD_SHAPE)
        .background(cardColour(CARD_TINT))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CARD_SHAPE)

/** The card of a task that is only shown: paler than [taskCard] and without its edge. */
@Composable
internal fun Modifier.quietTaskCard(): Modifier = clip(CARD_SHAPE).background(cardColour(QUIET_CARD_TINT))

/** The page's colour with so much [tint] of the colour tasks have in the calendar. */
@Composable
private fun cardColour(tint: Float): Color =
    with(MaterialTheme.colorScheme) { primaryContainer.copy(alpha = tint).compositeOver(background) }

/** The round tick on a card: marks the task [title] done, and when it [isChecked] takes that back (AC-39a). */
@Composable
internal fun TickButton(
    title: String,
    isChecked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val name = if (isChecked) Res.string.task_unmark_name else Res.string.today_mark_done
    val pressed = Modifier.toggleable(isChecked, enabled, Role.Checkbox) { onClick() }
    CardButton(stringResource(name, title), pressed, modifier, enabled) { RoundTick(isChecked) }
}

/** Move on a card: asks where to move the task [title]. */
@Composable
internal fun MoveButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val pressed = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    CardButton(stringResource(Res.string.task_move_name, title), pressed, modifier, enabled) {
        Icon(painterResource(Res.drawable.ic_move), null, tint = MaterialTheme.colorScheme.primary)
    }
}

/** An icon to press on a card, with its [name] for a screen reader; [pressed] is what a press does. */
@Composable
private fun CardButton(
    name: String,
    pressed: Modifier,
    modifier: Modifier,
    enabled: Boolean,
    icon: @Composable () -> Unit,
) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .then(pressed)
            .semantics { contentDescription = name }
            .alpha(if (enabled) 1f else TURNED_OFF_ALPHA),
        contentAlignment = Alignment.Center,
    ) {
        icon()
    }
}
