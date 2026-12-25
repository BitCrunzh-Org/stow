package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.HelperPushTaskDto
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.views.StayingTask
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_push_none
import app.stow.ui.resources.helper_push_only_private
import app.stow.ui.resources.helper_push_private
import app.stow.ui.resources.helper_pushed
import app.stow.ui.resources.helper_request_failed
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.push_cancel
import app.stow.ui.resources.push_confirm
import app.stow.ui.resources.push_moving
import app.stow.ui.resources.push_staying
import app.stow.ui.resources.push_undone
import app.stow.ui.resources.push_waiting
import app.stow.ui.resources.today_push
import app.stow.ui.resources.undo
import app.stow.ui.task.OverPage
import app.stow.ui.today.MESSAGE_TIME
import app.stow.ui.today.listed
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Below the tasks of [today] (slice 005 AC-34): the last push of the day with its undo, and the button for a push. */
@Composable
internal fun PushControls(
    pushing: HelperPushing,
    today: LocalDate,
) {
    val focus = rememberReturningFocus(pushing.isOpen)
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        pushing.made?.takeIf { it.push.date == today }?.let { PushNote(it, pushing) }
        if (pushing.isUndone) UndoneNote(pushing::undoneSaid)
        ChangeOutlinedButton(
            onClick = pushing::open,
            modifier = Modifier.focusRequester(focus).testTag(HelperTags.PUSH),
        ) {
            Text(stringResource(Res.string.today_push))
        }
    }
}

@Composable
private fun PushNote(
    made: PushMade,
    pushing: HelperPushing,
) {
    Surface(
        Modifier.fillMaxWidth().testTag(HelperTags.PUSH_NOTE),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val problem = pushing.undoProblem
            if (made.isSure || problem == null) {
                val words = if (made.isSure) Res.string.helper_pushed else Res.string.helper_send_no_answer
                Text(stringResource(words), Modifier.isReadOut(), style = MaterialTheme.typography.bodyLarge)
            }
            SendProblem(problem)
            ChangeOutlinedButton(onClick = pushing::undo, modifier = Modifier.testTag(HelperTags.PUSH_UNDO)) {
                Text(stringResource(Res.string.undo))
            }
        }
    }
}

@Composable
private fun UndoneNote(onSaid: () -> Unit) {
    LaunchedEffect(Unit) {
        delay(MESSAGE_TIME)
        onSaid()
    }
    Text(stringResource(Res.string.push_undone), Modifier.isReadOut(), style = MaterialTheme.typography.bodyLarge)
}

/** What a push would do, with Push only when it moves something. */
@Composable
internal fun PushSheet(
    pushing: HelperPushing,
    isWide: Boolean,
) {
    OverPage(isWide, HelperTags.PUSH_DIALOG, pushing::close) {
        Text(
            stringResource(Res.string.today_push),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        when (val answer = pushing.preview) {
            null -> {
                Text(stringResource(Res.string.push_waiting), style = MaterialTheme.typography.bodyLarge)
            }

            HelperPreviewResult.NoAnswer -> {
                Problem(Res.string.helper_request_failed)
            }

            HelperPreviewResult.NoAccess -> {
                Problem(Res.string.helper_send_not_allowed)
            }

            is HelperPreviewResult.Preview -> {
                PreviewWords(answer.preview)
                SendProblem(pushing.problem)
                if (answer.preview.moving.isNotEmpty() || answer.preview.privateMoving > 0) {
                    Button(
                        onClick = pushing::confirm,
                        modifier = Modifier.fillMaxWidth().testTag(HelperTags.PUSH_CONFIRM),
                    ) {
                        Text(stringResource(Res.string.push_confirm))
                    }
                }
            }
        }
        OutlinedButton(onClick = pushing::close, modifier = Modifier.fillMaxWidth().testTag(HelperTags.PUSH_CANCEL)) {
            Text(stringResource(Res.string.push_cancel))
        }
    }
}

/** The shared tasks by name and the private ones as a number only. */
@Composable
private fun PreviewWords(preview: HelperPushPreview) {
    val (moving, private, staying) = preview
    Column(Modifier.isReadOut(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            moving.isNotEmpty() -> {
                Column {
                    Line(pluralStringResource(Res.plurals.push_moving, moving.size, moving.size))
                    Text(listed(moving.asPhone()), style = MaterialTheme.typography.bodyMedium)
                }
                if (private > 0) Line(pluralStringResource(Res.plurals.helper_push_private, private, private))
            }

            private > 0 -> {
                Line(pluralStringResource(Res.plurals.helper_push_only_private, private, private))
            }

            else -> {
                Line(stringResource(Res.string.helper_push_none))
            }
        }
        if (staying.isNotEmpty()) Line(stringResource(Res.string.push_staying, listed(staying.asPhone())))
    }
}

@Composable
private fun Line(words: String) {
    Text(words, style = MaterialTheme.typography.bodyLarge)
}

private fun List<HelperPushTaskDto>.asPhone() = map { StayingTask(it.title, it.time) }
