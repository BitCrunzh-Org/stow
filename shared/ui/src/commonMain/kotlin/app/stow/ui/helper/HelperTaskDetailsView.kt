package app.stow.ui.helper

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.ActorDto
import app.stow.client.helper.HelperMove
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperTaskPlace
import app.stow.ui.next.AnchorIcon
import app.stow.ui.next.SCRIM_ALPHA
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_detail_type
import app.stow.ui.resources.helper_detail_when
import app.stow.ui.resources.helper_history_by_helper
import app.stow.ui.resources.helper_history_by_user
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.helper_waits
import app.stow.ui.resources.history_by_planner
import app.stow.ui.resources.history_empty
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.task_form_done_by
import app.stow.ui.resources.task_form_duration
import app.stow.ui.resources.task_form_energy
import app.stow.ui.resources.task_form_note
import app.stow.ui.resources.task_form_priority
import app.stow.ui.resources.task_form_repeat
import app.stow.ui.resources.task_sheet_close
import app.stow.ui.resources.task_sheet_history
import app.stow.ui.task.KeyboardStaysIn
import app.stow.ui.text.moveWhereWords
import app.stow.ui.text.plainWords
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

internal val SHEET_WIDTH = 560.dp

/**
 * An opened task over the page (slice 005 AC-24, AC-27, AC-48): how it stands with it and at once its [buttons], then
 * its details, its [subtasks] and, when the helper may see it, its move history with the [undo] of each move. The
 * [deleteButton] is last, far from the others. The close button, Escape and a press on the dimmed page close it.
 */
@Composable
internal fun TaskDetails(
    details: HelperOpenedTask,
    userNickname: String,
    isWide: Boolean,
    onClose: () -> Unit,
    buttons: @Composable () -> Unit,
    subtasks: @Composable () -> Unit,
    undo: @Composable (HelperMove) -> Unit,
    deleteButton: @Composable () -> Unit,
) {
    OverPage(isWide, HelperTags.DETAILS, onClose) {
        TitleRow(details, onClose)
        PlaceWords(details.place)
        buttons()
        Facts(details)
        subtasks()
        details.history?.let { History(it, userNickname, undo) }
        deleteButton()
    }
}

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

@Composable
private fun TitleRow(
    details: HelperOpenedTask,
    onClose: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                details.title,
                Modifier.weight(1f, fill = false).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            if (details.task.anchored) AnchorIcon()
        }
        IconButton(onClick = onClose, modifier = Modifier.testTag(HelperTags.DETAILS_CLOSE)) {
            Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.task_sheet_close))
        }
    }
}

@Composable
private fun Facts(details: HelperOpenedTask) {
    val task = details.task
    whenWords(details)?.let { Fact(Res.string.helper_detail_when, it) }
    Fact(Res.string.task_form_duration, details.durationMinutes.toString())
    Fact(Res.string.task_form_energy, stringResource(Res.string.helper_points, details.energy))
    Fact(Res.string.helper_detail_type, stringResource(task.type.plainWords()))
    Fact(Res.string.task_form_priority, stringResource(task.priority.plainWords()))
    repeatWords(task.repeat)?.let { Fact(Res.string.task_form_repeat, it) }
    task.doneBy?.let { Fact(Res.string.task_form_done_by, dateWords(it)) }
    details.note?.let { Fact(Res.string.task_form_note, it) }
}

/** How it stands with the task; nothing for one without a time in the plan. */
@Composable
private fun PlaceWords(place: HelperTaskPlace) {
    val (words, below) =
        when (place) {
            is HelperTaskPlace.InPlan -> {
                stringResource(place.row.status.words()) to
                    if (place.row.moved) movedWords(place.row.lastMove) else null
            }

            is HelperTaskPlace.Waiting -> {
                stringResource(Res.string.helper_waits) to place.since?.let { waitingSinceWords(it) }
            }

            is HelperTaskPlace.Expired -> {
                place.reason.words() to null
            }

            is HelperTaskPlace.Later -> {
                return
            }
        }
    Column {
        Text(words, style = MaterialTheme.typography.bodyLarge)
        below?.let { QuietText(it) }
    }
}

/** The day and time of the task; null when it has none. */
@Composable
private fun whenWords(details: HelperOpenedTask): String? =
    when (val place = details.place) {
        is HelperTaskPlace.InPlan -> listOf(dateWords(place.row.date), timeWords(place.row)).joinToString(", ")
        is HelperTaskPlace.Expired -> dateWords(place.date)
        is HelperTaskPlace.Later -> place.day?.let { dateWords(it) }
        is HelperTaskPlace.Waiting -> null
    }

/** One detail, read as one item. */
@Composable
private fun Fact(
    label: StringResource,
    value: String,
) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        QuietText(stringResource(label))
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The task's [moves], newest first: from where to where, why, and who moved it. */
@Composable
private fun History(
    moves: List<HelperMove>,
    userNickname: String,
    undo: @Composable (HelperMove) -> Unit,
) {
    Column(Modifier.testTag(HelperTags.HISTORY), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(Res.string.task_sheet_history),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        if (moves.isEmpty()) {
            Text(stringResource(Res.string.history_empty), style = MaterialTheme.typography.bodyMedium)
        }
        moves.forEach { move ->
            Column {
                Column(Modifier.testTag(HelperTags.move(move.id)).semantics(mergeDescendants = true) {}) {
                    Text(moveWhereWords(move.fromDate, move.to), style = MaterialTheme.typography.bodyLarge)
                    Text(whyWords(move), style = MaterialTheme.typography.bodyMedium)
                    QuietText(whoWords(move.actor, userNickname))
                }
                undo(move)
            }
        }
    }
}

@Composable
private fun whoWords(
    actor: ActorDto,
    userNickname: String,
): String =
    when (actor) {
        ActorDto.PLANNER -> stringResource(Res.string.history_by_planner)
        ActorDto.USER -> stringResource(Res.string.helper_history_by_user, userNickname)
        ActorDto.HELPER -> stringResource(Res.string.helper_history_by_helper)
    }
