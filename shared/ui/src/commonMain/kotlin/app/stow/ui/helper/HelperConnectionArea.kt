package app.stow.ui.helper

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperConnectionResponse
import app.stow.domain.helper.Permission
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_area_connection
import app.stow.ui.resources.helper_ask_more
import app.stow.ui.resources.helper_asked_about
import app.stow.ui.resources.helper_asked_title
import app.stow.ui.resources.helper_connected_with
import app.stow.ui.resources.helper_leave
import app.stow.ui.resources.helper_leave_about
import app.stow.ui.resources.helper_leave_cancel
import app.stow.ui.resources.helper_leave_confirm
import app.stow.ui.resources.helper_leave_name
import app.stow.ui.resources.helper_leave_question
import app.stow.ui.resources.helper_leave_question_name
import app.stow.ui.resources.helper_may_about
import app.stow.ui.resources.helper_may_title
import app.stow.ui.resources.helper_request_failed
import app.stow.ui.resources.helper_setup_about
import app.stow.ui.resources.helper_setup_title
import app.stow.ui.resources.helper_setup_until
import app.stow.ui.text.dayMonth
import app.stow.ui.today.hourMinute
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/**
 * The Connection area (slice 005 AC-28): what the helper may do now, what waits for the user, setup rights, the
 * [alertSettings], and Leave when [canLeave]. [now] is null while it is not known, as during a pause. "Ask for more"
 * opens a page of its own here, which is closed when another area is chosen.
 */
@Composable
internal fun ConnectionArea(
    now: HelperConnectionResponse?,
    zone: TimeZone,
    requests: ConnectionRequests,
    alertSettings: @Composable () -> Unit,
    canLeave: Boolean,
    isLeaving: Boolean,
    onLeave: () -> Unit,
) {
    val connected = now?.takeIf { it.state == ConnectionState.CONNECTED }
    val nickname = now?.nickname.orEmpty()
    var isAsking by remember { mutableStateOf(false) }
    // The button is a new one after the page for choosing, and takes the focus back once.
    var comesBack by remember { mutableStateOf(false) }
    LaunchedEffect(connected == null) { if (connected == null) isAsking = false }

    if (connected != null && isAsking) {
        val close = {
            isAsking = false
            comesBack = true
        }
        val start = remember(connected) { (connected.asked ?: connected.permissions).toSet() + Permission.SEE_PLAN }
        val problem = if (requests.failed == Request.Ask) Res.string.helper_request_failed else null
        ChoosePermissions(
            start,
            nickname,
            problem,
            canSend = { it != start },
            onSend = { chosen -> requests.send(Request.Ask, close) { ask(chosen) } },
            onBack = close,
        )
        return
    }
    Column {
        PageHeading(stringResource(Res.string.helper_area_connection))
        if (connected != null) QuietText(stringResource(Res.string.helper_connected_with, nickname))
    }
    connected?.let {
        val about = stringResource(Res.string.helper_may_about, nickname)
        Panel(stringResource(Res.string.helper_may_title), about, Modifier.testTag(HelperTags.PERMISSIONS)) {
            PermissionLines(it.permissions)
            AskMoreButton(comesBack, { comesBack = false }) {
                requests.forgetFailure()
                isAsking = true
            }
        }
    }
    now?.asked?.let {
        val about = stringResource(Res.string.helper_asked_about, nickname)
        Panel(stringResource(Res.string.helper_asked_title), about, Modifier.testTag(HelperTags.ASKED)) {
            PermissionLines(it)
        }
    }
    connected?.setupUntil?.let { SetupPanel(it, zone) }
    alertSettings()
    if (canLeave) LeaveButton(now?.nickname, isLeaving, onLeave)
}

@Composable
private fun AskMoreButton(
    takesFocus: Boolean,
    onFocusTaken: () -> Unit,
    onAsk: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    OutlinedButton(
        onClick = onAsk,
        modifier = Modifier.padding(top = 12.dp).focusRequester(focus).testTag(HelperTags.ASK_MORE),
    ) {
        Text(stringResource(Res.string.helper_ask_more))
    }
    LaunchedEffect(focus) {
        if (takesFocus) {
            focus.requestFocus()
            onFocusTaken()
        }
    }
}

/** What the setup rights add, and when they end in [zone] (AC-14). */
@Composable
private fun SetupPanel(
    until: Instant,
    zone: TimeZone,
) {
    val end = until.toLocalDateTime(zone)
    val untilWords =
        stringResource(Res.string.helper_setup_until, end.date.format(dayMonth), end.time.format(hourMinute))
    Panel(stringResource(Res.string.helper_setup_title), untilWords, Modifier.testTag(HelperTags.SETUP)) {
        Text(stringResource(Res.string.helper_setup_about), style = MaterialTheme.typography.bodyLarge)
    }
}

/** Opens [LeaveQuestion]; the focus comes back here when that is closed (AC-44). */
@Composable
private fun LeaveButton(
    userNickname: String?,
    isLeaving: Boolean,
    onLeave: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var hasBeenOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isLeaving) {
        if (hasBeenOpen && !isLeaving) focus.requestFocus()
        hasBeenOpen = isLeaving
    }
    TextButton(onClick = onLeave, modifier = Modifier.focusRequester(focus).testTag(HelperTags.LEAVE)) {
        val words = userNickname?.let { stringResource(Res.string.helper_leave_name, it) }
        Text(words ?: stringResource(Res.string.helper_leave))
    }
}

/** Asks before the helper leaves, and says what happens (AC-16). A pause does not tell the [userNickname]. */
@Composable
internal fun LeaveQuestion(
    userNickname: String?,
    isWide: Boolean,
    hasFailed: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    OverPage(isWide, HelperTags.LEAVE_DIALOG, onCancel) {
        val words = userNickname?.let { stringResource(Res.string.helper_leave_question_name, it) }
        Text(
            words ?: stringResource(Res.string.helper_leave_question),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        Text(stringResource(Res.string.helper_leave_about), style = MaterialTheme.typography.bodyLarge)
        if (hasFailed) Problem(Res.string.helper_request_failed)
        Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth().testTag(HelperTags.LEAVE_CONFIRM)) {
            Text(stringResource(Res.string.helper_leave_confirm))
        }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().testTag(HelperTags.LEAVE_CANCEL)) {
            Text(stringResource(Res.string.helper_leave_cancel))
        }
    }
}
