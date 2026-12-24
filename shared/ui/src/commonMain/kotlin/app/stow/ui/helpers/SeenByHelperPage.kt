package app.stow.ui.helpers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.NotificationPermission
import app.stow.client.helpers.SeenByHelperState
import app.stow.domain.Now
import app.stow.ui.helper.ConnectionArea
import app.stow.ui.helper.ConnectionRequests
import app.stow.ui.helper.HelperFrame
import app.stow.ui.helper.LocalReadOnly
import app.stow.ui.helper.Problem
import app.stow.ui.helper.isReadOut
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_try_again
import app.stow.ui.resources.helpers_back
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.helpers_seen
import app.stow.ui.resources.helpers_seen_about
import app.stow.ui.resources.helpers_seen_alerts
import app.stow.ui.resources.helpers_seen_paused
import app.stow.ui.text.dayMonth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.format
import kotlinx.datetime.toInstant
import org.jetbrains.compose.resources.stringResource

/**
 * What [helper] sees of the plan of the user, [userNickname], on the user's phone (slice 005 AC-12): the helper's own
 * pages, read only, or why there is nothing to see. [now] is when the answer came, in [zone]. The way back stays below
 * the helper's pages, also under an opened task.
 */
@Composable
internal fun SeenByHelperPage(
    state: SeenByHelperState,
    helper: ConnectedHelperDto,
    userNickname: String,
    now: Now,
    zone: TimeZone,
    actions: SeenByHelperActions,
) {
    if (state is SeenByHelperState.Shown) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Title(helper.nickname)
                Text(
                    stringResource(Res.string.helpers_seen_about, helper.nickname),
                    Modifier.testTag(HelpersTags.SEEN_ABOUT),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            HorizontalDivider()
            Box(Modifier.weight(1f)) { HelpersOwnPages(state.plan, helper, userNickname, now, zone) }
            HorizontalDivider()
            QuietButton(Res.string.helpers_back, HelpersTags.BACK, actions::back)
        }
    } else {
        NothingToSee(state, helper.nickname, actions)
    }
}

@Composable
private fun Title(helperNickname: String) {
    Text(
        stringResource(Res.string.helpers_seen, helperNickname),
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
    )
}

/** What went wrong stays above the part that scrolls, as on the pages of the lists. */
@Composable
private fun NothingToSee(
    state: SeenByHelperState,
    helperNickname: String,
    actions: SeenByHelperActions,
) {
    Column(Modifier.fillMaxSize()) {
        if (state == SeenByHelperState.NoContact) {
            val place = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp)
            Problem(Res.string.helpers_no_contact, place, HelpersTags.LIST_PROBLEM)
        }
        ScrollingPage {
            Title(helperNickname)
            when (state) {
                is SeenByHelperState.Paused -> {
                    val until = state.until.format(dayMonth)
                    val words = stringResource(Res.string.helpers_seen_paused, helperNickname, until)
                    BodyText(words, Modifier.testTag(HelpersTags.SEEN_PAUSED).isReadOut())
                }

                SeenByHelperState.NoContact -> {
                    OtherButton(Res.string.helper_try_again, HelpersTags.LIST_RETRY, onClick = actions::retry)
                }

                // Without a connection the page closes at once.
                SeenByHelperState.Asking, SeenByHelperState.NotConnected, is SeenByHelperState.Shown -> {
                    BodyText(stringResource(Res.string.helper_checking))
                }
            }
            QuietButton(Res.string.helpers_back, HelpersTags.BACK, actions::back)
        }
    }
}

/**
 * The web app's own frame with [plan]. What changes something is turned off there. Should a button not be, nothing is
 * sent all the same, as there is nothing here to send it with.
 */
@Composable
private fun HelpersOwnPages(
    plan: HelperPlan,
    helper: ConnectedHelperDto,
    userNickname: String,
    now: Now,
    zone: TimeZone,
) {
    val connection =
        HelperConnectionResponse(
            state = ConnectionState.CONNECTED,
            nickname = userNickname,
            permissions = helper.permissions,
            asked = helper.request?.permissions,
            changed = null,
            setupUntil = helper.setupUntil,
        )
    val fetchedAt = now.date.atTime(now.time).toInstant(zone)
    val scope = rememberCoroutineScope()
    val requests = remember { ConnectionRequests(connection = null, scope) }
    CompositionLocalProvider(LocalReadOnly provides true) {
        HelperFrame(
            state = HelperPlanState.Shown(connection, plan, fetchedAt, unreachable = false),
            now = now,
            zone = zone,
            helperNickname = helper.nickname,
            signOutFailed = false,
            onSignOut = {},
            sendActions = { HelperSendResult.NoAccess },
            loadPushPreview = { HelperPreviewResult.NoAccess },
            sendSettings = { HelperSendResult.NoAccess },
            sendHandled = { HelperSendResult.NoAccess },
            notifications = NoNotifications,
        ) {
            // In place of the alert settings, which are the helper's own matter.
            val alerts: @Composable () -> Unit = {
                if (plan.alertSettings != null) {
                    val words = stringResource(Res.string.helpers_seen_alerts, helper.nickname)
                    BodyText(words, Modifier.testTag(HelpersTags.SEEN_ALERTS))
                }
            }
            ConnectionArea(connection, zone, requests, alerts, canLeave = true, isLeaving = false, onLeave = {})
        }
    }
}

/** The phone has no browser to ask. */
private object NoNotifications : BrowserNotifications {
    override val permission = MutableStateFlow(NotificationPermission.UNSUPPORTED)

    override fun ask() = Unit

    override fun show(
        title: String,
        onOpen: () -> Unit,
    ) = Unit
}
