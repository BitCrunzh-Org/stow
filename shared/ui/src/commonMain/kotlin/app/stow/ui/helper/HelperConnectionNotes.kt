package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.PermissionsChanged
import app.stow.client.helper.HelperConnection
import app.stow.domain.helper.Permission
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_changed_about
import app.stow.ui.resources.helper_changed_added
import app.stow.ui.resources.helper_changed_removed
import app.stow.ui.resources.helper_changed_title
import app.stow.ui.resources.helper_ended
import app.stow.ui.resources.helper_ended_ok_name
import app.stow.ui.resources.helper_note_ok
import app.stow.ui.resources.helper_request_failed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the helper does about the connection, one of each at a time. */
internal sealed interface Request {
    data object Ask : Request

    data object Leave : Request

    data class Seen(
        val change: PermissionsChanged,
    ) : Request

    data class EndConfirmed(
        val noteId: Long,
    ) : Request
}

/**
 * Sends the helper's requests in [scope], and holds which one the server did not carry out. Without a [connection], as
 * when the user looks at the helper's pages, nothing is sent.
 */
internal class ConnectionRequests(
    private val connection: HelperConnection?,
    private val scope: CoroutineScope,
) {
    private val sending = mutableSetOf<Request>()

    /** The last request, when it failed: it can be tried again. */
    var failed by mutableStateOf<Request?>(null)
        private set

    /** Does [what] unless it is on its way already; [onDone] when the server has done it. */
    fun send(
        what: Request,
        onDone: () -> Unit = {},
        request: suspend HelperConnection.() -> Boolean,
    ) {
        if (connection == null || !sending.add(what)) return
        forgetFailure()
        scope.launch {
            val isDone = connection.request()
            sending -= what
            if (isDone) onDone() else failed = what
        }
    }

    fun forgetFailure() {
        failed = null
    }
}

/**
 * What the user has changed (slice 005 AC-11) and connections that have ended (AC-16), each told until the helper
 * says OK and the server knows it.
 */
@Composable
internal fun ConnectionNotes(
    now: HelperConnectionResponse?,
    requests: ConnectionRequests,
) {
    now?.changed?.let { change ->
        val seen = Request.Seen(change)
        ChangedNote(change, now.nickname.orEmpty(), requests.failed == seen) { requests.send(seen) { markSeen(now) } }
    }
    now?.ended.orEmpty().forEach { note ->
        key(note.id) {
            val confirmed = Request.EndConfirmed(note.id)
            val tag = HelperTags.ended(note.id)
            EndedNote(note, tag, HelperTags.endedOk(note.id), requests.failed == confirmed) {
                requests.send(confirmed) { confirmEnded(note) }
            }
        }
    }
}

@Composable
private fun ChangedNote(
    change: PermissionsChanged,
    userNickname: String,
    hasFailed: Boolean,
    onOk: () -> Unit,
) {
    val about = stringResource(Res.string.helper_changed_about, userNickname)
    Panel(stringResource(Res.string.helper_changed_title), about, Modifier.isReadOut()) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ChangedLines(Res.string.helper_changed_added, change.added, HelperTags.CHANGED_ADDED)
            ChangedLines(Res.string.helper_changed_removed, change.removed, HelperTags.CHANGED_REMOVED)
            OkButton(HelperTags.CHANGED_OK, hasFailed, onOk)
        }
    }
}

/** The [permissions] under [title]; nothing when there are none. */
@Composable
private fun ChangedLines(
    title: StringResource,
    permissions: List<Permission>,
    tag: String,
) {
    if (permissions.isEmpty()) return
    Column(Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        PermissionLines(permissions)
    }
}

/** The connection in [note] has ended (AC-16); the phone tells it to the user too. */
@Composable
internal fun EndedNote(
    note: EndedConnectionDto,
    tag: String,
    okTag: String,
    hasFailed: Boolean,
    onOk: () -> Unit,
) {
    val words = stringResource(Res.string.helper_ended, note.nickname)
    Panel(words, below = null, Modifier.testTag(tag).isReadOut()) {
        OkButton(okTag, hasFailed, onOk, stringResource(Res.string.helper_ended_ok_name, note.nickname))
    }
}

/** Says "OK", and to a screen reader the [name], if any, which tells several notes apart. */
@Composable
private fun OkButton(
    tag: String,
    hasFailed: Boolean,
    onOk: () -> Unit,
    name: String? = null,
) {
    val named = if (name == null) Modifier else Modifier.semantics { contentDescription = name }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hasFailed) Problem(Res.string.helper_request_failed)
        Button(onClick = onOk, modifier = named.testTag(tag)) { Text(stringResource(Res.string.helper_note_ok)) }
    }
}

/** Screen readers say it when it appears. */
internal fun Modifier.isReadOut() = semantics { liveRegion = LiveRegionMode.Polite }
