package app.stow.ui.helpers

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.EndedConnectionDto
import app.stow.ui.LocalDialogModifier
import app.stow.ui.helper.EndedNote
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_setup_title
import app.stow.ui.resources.helpers_pause
import app.stow.ui.resources.helpers_pause_about
import app.stow.ui.resources.helpers_pause_title
import app.stow.ui.resources.helpers_remove
import app.stow.ui.resources.helpers_remove_about
import app.stow.ui.resources.helpers_remove_cancel
import app.stow.ui.resources.helpers_remove_confirm
import app.stow.ui.resources.helpers_remove_question
import app.stow.ui.resources.helpers_remove_waiting_about
import app.stow.ui.resources.helpers_setup_about
import app.stow.ui.resources.helpers_setup_give
import app.stow.ui.settings.Heading
import app.stow.ui.task.DateDialog
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource

/** Connections the helper has ended, each told until the user says OK and the server knows it (AC-16). */
@Composable
internal fun EndedNotes(
    ended: List<EndedConnectionDto>,
    onOk: (EndedConnectionDto) -> Unit,
) {
    ended.forEach { note ->
        key(note.id) {
            // What went wrong is said at the top of the page.
            EndedNote(note, HelpersTags.ended(note.id), HelpersTags.endedOk(note.id), hasFailed = false) { onOk(note) }
        }
    }
}

/** Giving setup rights (slice 005 AC-14), said in full before they are given. */
@Composable
internal fun SetupPart(
    nickname: String,
    onGive: () -> Unit,
) {
    Heading(Res.string.helper_setup_title)
    BodyText(stringResource(Res.string.helpers_setup_about, nickname))
    OtherButton(Res.string.helpers_setup_give, HelpersTags.SETUP_GIVE, onClick = onGive)
}

/** Pausing until a day after [today] (slice 005 AC-15), as the pause ends when that day begins. */
@Composable
internal fun PausePart(
    nickname: String,
    today: () -> LocalDate,
    onPause: (LocalDate) -> Unit,
) {
    // The first day that can be chosen, while the user is choosing.
    var first by remember(nickname) { mutableStateOf<LocalDate?>(null) }
    Heading(Res.string.helpers_pause_title)
    BodyText(stringResource(Res.string.helpers_pause_about, nickname))
    OtherButton(Res.string.helpers_pause, HelpersTags.PAUSE) { first = today().plus(1, DateTimeUnit.DAY) }
    first?.let { tomorrow ->
        DateDialog(
            start = null,
            onPick = { day ->
                first = null
                onPause(day)
            },
            onCancel = { first = null },
            first = tomorrow,
        )
    }
}

/**
 * Removing the [helper], or turning a waiting one away (slice 005 AC-16), asked about once. The question goes away
 * when it is no longer about the same helper.
 */
@Composable
internal fun RemovePart(
    helper: ConnectedHelperDto,
    onRemove: () -> Unit,
) {
    var isAsking by remember(helper.nickname, helper.waiting) { mutableStateOf(false) }
    QuietButton(Res.string.helpers_remove, HelpersTags.REMOVE) { isAsking = true }
    if (!isAsking) return
    val about = if (helper.waiting) Res.string.helpers_remove_waiting_about else Res.string.helpers_remove_about
    AlertDialog(
        onDismissRequest = { isAsking = false },
        modifier = LocalDialogModifier.current.testTag(HelpersTags.REMOVE_DIALOG),
        confirmButton = {
            // Closed at once, so that a problem can be seen on the page.
            TextButton(
                onClick = {
                    isAsking = false
                    onRemove()
                },
                modifier = Modifier.testTag(HelpersTags.REMOVE_CONFIRM),
            ) {
                Text(stringResource(Res.string.helpers_remove_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { isAsking = false }, modifier = Modifier.testTag(HelpersTags.REMOVE_CANCEL)) {
                Text(stringResource(Res.string.helpers_remove_cancel))
            }
        },
        title = { Text(stringResource(Res.string.helpers_remove_question, helper.nickname)) },
        text = { Text(stringResource(about, helper.nickname)) },
    )
}
