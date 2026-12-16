package app.stow.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.PreviewSource
import app.stow.client.views.PushScreen
import app.stow.client.views.PushUndo
import app.stow.client.views.StayingTask
import app.stow.ui.resources.Res
import app.stow.ui.resources.push_cancel
import app.stow.ui.resources.push_confirm
import app.stow.ui.resources.push_list_and
import app.stow.ui.resources.push_list_comma
import app.stow.ui.resources.push_local_preview
import app.stow.ui.resources.push_moving
import app.stow.ui.resources.push_staying
import app.stow.ui.resources.push_staying_at
import app.stow.ui.resources.push_undo
import app.stow.ui.resources.push_undo_too_late
import app.stow.ui.resources.push_undo_try_again
import app.stow.ui.resources.push_undone
import app.stow.ui.resources.push_waiting
import app.stow.ui.resources.today_push
import kotlinx.coroutines.delay
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** How long the push Undo's outcome shows before it goes. */
private val MESSAGE_TIME = 6.seconds

private const val SCRIM_ALPHA = 0.32f

/** The bottom of the list: the push Undo's outcome, its Undo button (all day) and "Push the rest of today". */
@Composable
internal fun PushControls(
    showPush: Boolean,
    push: PushScreenState,
    actions: PushActions,
) {
    push.message?.let { message -> UndoMessage(message, actions) }
    if (push.undoOffered) {
        OutlinedButton(onClick = actions::undoPush, modifier = Modifier.fillMaxWidth().testTag(TodayTags.PUSH_UNDO)) {
            Text(stringResource(Res.string.push_undo))
        }
    }
    if (showPush) {
        OutlinedButton(onClick = actions::openPush, modifier = Modifier.fillMaxWidth().testTag(TodayTags.PUSH)) {
            Text(stringResource(Res.string.today_push))
        }
    }
}

@Composable
private fun UndoMessage(
    message: PushUndo,
    actions: PushActions,
) {
    val words = message.words() ?: return
    LaunchedEffect(message) {
        delay(MESSAGE_TIME)
        actions.pushMessageShown()
    }
    Text(
        stringResource(words),
        Modifier.testTag(TodayTags.PUSH_MESSAGE).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** The words for an Undo outcome; none when there was nothing to undo. */
private fun PushUndo.words(): StringResource? =
    when (this) {
        PushUndo.TakenOut, is PushUndo.Sent -> Res.string.push_undone
        PushUndo.TryAgain -> Res.string.push_undo_try_again
        PushUndo.TooLate -> Res.string.push_undo_too_late
        PushUndo.NothingToUndo -> null
    }

/** The push screen (AC-28) over the list: waiting, then what will happen, with Confirm and Cancel. */
@Composable
internal fun PushOverlay(
    push: PushScreenState,
    actions: PushActions,
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                // Hidden from screen readers: the Cancel button says the same in words.
                .clearAndSetSemantics {}
                .clickable(onClick = actions::cancelPush),
        )
        Surface(
            Modifier.align(Alignment.Center).fillMaxWidth().padding(16.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val preview = push.preview
                if (preview == null) {
                    Text(
                        stringResource(Res.string.push_waiting),
                        Modifier.testTag(TodayTags.PUSH_LOADING),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                } else {
                    PreviewText(preview)
                    Button(
                        onClick = actions::confirmPush,
                        modifier = Modifier.fillMaxWidth().testTag(TodayTags.PUSH_CONFIRM),
                    ) {
                        Text(stringResource(Res.string.push_confirm))
                    }
                }
                OutlinedButton(
                    onClick = actions::cancelPush,
                    modifier = Modifier.fillMaxWidth().testTag(TodayTags.PUSH_CANCEL),
                ) {
                    Text(stringResource(Res.string.push_cancel))
                }
            }
        }
    }
}

@Composable
private fun PreviewText(preview: PushScreen) {
    val moving = preview.text.movingCount
    Text(
        pluralStringResource(Res.plurals.push_moving, moving, moving),
        Modifier.testTag(TodayTags.PUSH_MOVING),
        style = MaterialTheme.typography.titleMedium,
    )
    val staying = preview.text.staying
    if (staying.isNotEmpty()) {
        Text(
            stringResource(Res.string.push_staying, listed(staying)),
            Modifier.testTag(TodayTags.PUSH_STAYING),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    if (preview.source == PreviewSource.LOCAL) {
        Text(
            stringResource(Res.string.push_local_preview),
            Modifier.testTag(TodayTags.PUSH_SOURCE_LOCAL),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** The staying tasks as one list, such as "Medicin kl. 20:00, Opvask og Tandlæge kl. 15:20". */
@Composable
private fun listed(staying: List<StayingTask>): String {
    val names =
        staying.map { task ->
            val time = task.time?.format(hourMinute)
            if (time == null) task.title else stringResource(Res.string.push_staying_at, task.title, time)
        }
    val head = names.dropLast(1)
    if (head.isEmpty()) return names.last()
    val first = head.reduce { list, name -> stringResource(Res.string.push_list_comma, list, name) }
    return stringResource(Res.string.push_list_and, first, names.last())
}
