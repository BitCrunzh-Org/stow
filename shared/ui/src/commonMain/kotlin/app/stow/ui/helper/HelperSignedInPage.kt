package app.stow.ui.helper

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import app.stow.api.helper.ConnectionState
import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.HelperActionSender
import app.stow.client.helper.HelperConnection
import app.stow.client.helper.HelperInvitation
import app.stow.client.helper.HelperPlanHolder
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSession
import app.stow.client.helper.InvitationState
import app.stow.client.sync.planNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** How often the time is read again, so that a task whose time has passed shows it. */
private val CLOCK_INTERVAL = 30.seconds

/**
 * The helper view with its time, Sign out, and what the helper does about an invitation and the connection. An
 * opened [invitation] lies in place of the areas, until an answer that may not have arrived turns out to have.
 * [opensAttention] is as in [HelperFrame].
 */
@Composable
internal fun SignedInPage(
    nickname: String,
    session: HelperSession,
    plan: HelperPlanHolder,
    invitation: HelperInvitation,
    connection: HelperConnection,
    sender: HelperActionSender,
    notifications: BrowserNotifications,
    opensAttention: Flow<Unit>,
    clock: Clock,
    zone: () -> TimeZone,
) {
    val scope = rememberCoroutineScope()
    val planState by plan.state.collectAsState()
    val connectionNow by plan.connection.collectAsState()
    val invitationState by invitation.state.collectAsState()
    val signOut = remember(session) { SigningOut(session, scope) }
    val requests = remember(connection) { ConnectionRequests(connection, scope) }
    val time = timeNow(clock, planState)

    val hasArrived = hasArrived(invitationState, planState)
    LaunchedEffect(hasArrived) { if (hasArrived) invitation.close() }
    val isInvited = invitationState != InvitationState.None && !hasArrived

    val hasConnection = connectionNow?.let { it.state != ConnectionState.NONE } ?: false
    // The server says nothing else of the connection during a pause.
    val canLeave = hasConnection || planState is HelperPlanState.Paused
    var isLeaving by remember { mutableStateOf(false) }
    LaunchedEffect(canLeave, isInvited) { if (!canLeave || isInvited) isLeaving = false }
    val leaveQuestion: @Composable (Boolean) -> Unit = { isWide ->
        LeaveQuestion(
            connectionNow?.nickname,
            isWide,
            hasFailed = requests.failed == Request.Leave,
            onConfirm = { requests.send(Request.Leave, { isLeaving = false }) { leave() } },
            onCancel = { isLeaving = false },
        )
    }

    val invitationPages: @Composable () -> Unit = { InvitationPages(invitationState, invitation, scope) }

    val here = zone()
    HelperFrame(
        planState,
        planNow(time, settings = null, here),
        here,
        nickname,
        signOut.hasFailed,
        signOut::start,
        sender::send,
        sender::pushPreview,
        sender::sendSettings,
        sender::markHandled,
        notifications,
        hidden = plan.hidden,
        opensAttention = opensAttention,
        invitationPage = invitationPages.takeIf { isInvited },
        overlay = leaveQuestion.takeIf { isLeaving && canLeave && !isInvited },
        notes = { ConnectionNotes(connectionNow, requests) },
    ) { alertSettings ->
        ConnectionArea(connectionNow, here, requests, alertSettings, canLeave, isLeaving) {
            requests.forgetFailure()
            isLeaving = true
        }
    }
}

/** Whether the helper's answer, which got no answer itself, did reach the server: there is a plan, or it waits. */
private fun hasArrived(
    invitation: InvitationState,
    plan: HelperPlanState,
): Boolean {
    val isUnsure = invitation is InvitationState.Offer && invitation.unanswered
    return isUnsure && (plan is HelperPlanState.Shown || plan == HelperPlanState.NotConnected(waiting = true))
}

/** Read again with each answer from the server too, so a new day in the plan is never ahead of the time shown. */
@Composable
private fun timeNow(
    clock: Clock,
    planState: HelperPlanState,
): Instant {
    var time by remember { mutableStateOf(clock.now()) }
    LaunchedEffect(planState) {
        while (true) {
            time = clock.now()
            delay(CLOCK_INTERVAL)
        }
    }
    return time
}

/** Sign out, sent once at a time. */
private class SigningOut(
    private val session: HelperSession,
    private val scope: CoroutineScope,
) {
    private var isSending = false
    var hasFailed by mutableStateOf(false)
        private set

    fun start() {
        if (isSending) return
        isSending = true
        hasFailed = false
        scope.launch {
            hasFailed = !session.signOut()
            isSending = false
        }
    }
}
