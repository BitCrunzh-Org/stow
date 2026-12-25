package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperTaskAction
import app.stow.client.helper.HelperTaskActions
import app.stow.client.helper.HelperTaskRow
import app.stow.client.helper.HelperTasksView
import app.stow.domain.Now
import app.stow.ui.next.AnchorIcon
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.ic_moved
import app.stow.ui.resources.subtask_progress
import app.stow.ui.task.taskCard
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The space beside what is on a card. */
private val CARD_SIDE = 8.dp

/** What the helper can do with a task right on its card in Plan; null is what they cannot. */
internal class CardActions(
    val tick: (() -> Unit)?,
    /** The tick is checked: a press takes back that the task is done. */
    val isDone: Boolean,
    val move: (() -> Unit)?,
    /** The page of Move is open from this card. */
    val isMoving: Boolean,
)

/** For the card of [row], each only when the helper may and it fits the task (slice 005 AC-22, AC-49). */
@Composable
internal fun cardActions(
    row: HelperTaskRow,
    shown: HelperPlanState.Shown,
    now: Now,
    doing: HelperDoing,
    openTask: OpenTask?,
): CardActions {
    val task = remember(shown.plan, row, now) { HelperTasksView.opened(shown.plan, row.taskId, row.repeatDate, now) }
    val allowed = task?.let { HelperTaskActions.allowed(it, shown.connection) }.orEmpty()
    val moved = doing.moving.choice?.task
    val canUnmark = task != null && HelperTaskActions.canUnmark(shown.plan, task, shown.connection, now)
    val isDone = doing.marks.isDone(row, shown)
    return CardActions(
        tick =
            task
                ?.takeIf { HelperTaskAction.DONE in allowed || canUnmark }
                ?.let { { if (isDone) doing.marks.takeBack(it) else doing.marks.hold(it, isDone = true) } },
        isDone = isDone,
        // Never an Anchored task, whatever the helper may do.
        move =
            task
                ?.takeIf { HelperTaskAction.MOVE in allowed && !row.anchored }
                ?.let { { doing.moving.open(it, fromCard = true) } },
        // From an opened task the page goes back to that.
        isMoving = openTask == null && moved?.isAt(row) == true,
    )
}

private fun HelperOpenedTask.isAt(row: HelperTaskRow) = task.id == row.taskId && repeatDate == row.repeatDate

/**
 * A task of the day on a card of its own (slice 005 AC-49): pressing it opens it, and the round tick and Move are on
 * the same line on a wide page and below on a phone, where the words need the whole width.
 */
@Composable
internal fun TaskCard(
    row: HelperTaskRow,
    catalogue: PictogramCatalogue?,
    actions: CardActions,
    isWide: Boolean,
    isOpen: Boolean,
    onOpen: () -> Unit,
) {
    val tag = HelperTags.task(row.taskId, row.repeatDate)
    val hasButtons = actions.tick != null || actions.move != null
    if (isWide) {
        Row(Modifier.fillMaxWidth().taskCard().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { OpeningRow(tag, isOpen, onOpen, CARD_SIDE) { TaskText(row, catalogue) } }
            if (hasButtons) CardButtons(row, actions)
        }
    } else {
        Column(Modifier.fillMaxWidth().taskCard()) {
            OpeningRow(tag, isOpen, onOpen, CARD_SIDE) { TaskText(row, catalogue) }
            if (hasButtons) Box(Modifier.align(Alignment.End).padding(end = 4.dp)) { CardButtons(row, actions) }
        }
    }
}

@Composable
private fun CardButtons(
    row: HelperTaskRow,
    actions: CardActions,
) {
    val moveFocus = remember { FocusRequester() }
    var wasMoving by remember { mutableStateOf(false) }
    LaunchedEffect(actions.isMoving) {
        if (wasMoving && !actions.isMoving && actions.move != null) moveFocus.requestFocus()
        wasMoving = actions.isMoving
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.tick?.let {
            val tag = HelperTags.rowDone(row.taskId, row.repeatDate)
            ChangeTick(row.title, actions.isDone, it, Modifier.testTag(tag))
        }
        actions.move?.let {
            val tag = HelperTags.rowMove(row.taskId, row.repeatDate)
            ChangeMove(row.title, it, Modifier.focusRequester(moveFocus).testTag(tag))
        }
        // The ticks are below each other also on an Anchored task.
        if (actions.move == null) Spacer(Modifier.size(48.dp))
    }
}

@Composable
private fun RowScope.TaskText(
    row: HelperTaskRow,
    catalogue: PictogramCatalogue?,
) {
    TaskPicture(row.pictogram, row.type, catalogue)
    BesideOrBelow(end = { TimeAndPoints(row) }, Modifier.weight(1f)) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(row.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
                if (row.anchored) AnchorIcon(Modifier.size(18.dp))
                // Decorative: the line below says that it moved.
                if (row.moved) Icon(painterResource(Res.drawable.ic_moved), null, Modifier.size(18.dp))
            }
            StatusText(row.status)
            row.progress?.let { QuietText(stringResource(Res.string.subtask_progress, it.done, it.total)) }
            if (row.moved) QuietText(movedWords(row.lastMove))
        }
    }
}

@Composable
private fun TimeAndPoints(row: HelperTaskRow) {
    Text(timeWords(row), style = MaterialTheme.typography.bodyMedium)
    QuietText(stringResource(Res.string.helper_points, row.energy))
}
