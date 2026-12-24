package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.HelperActionSender
import app.stow.client.helper.HelperConnection
import app.stow.client.helper.HelperInvitation
import app.stow.client.helper.HelperLink
import app.stow.client.helper.HelperPlanHolder
import app.stow.client.helper.HelperSession
import app.stow.client.helper.HelperState
import app.stow.client.helper.InvitationState
import app.stow.ui.OpenedLinks
import app.stow.ui.QuietScreen
import app.stow.ui.SignInRoot
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_invitation_sign_in
import app.stow.ui.resources.helper_try_again
import app.stow.ui.resources.sign_in_problem_try_later
import app.stow.ui.signin.SignInFlow
import app.stow.ui.signin.SignInPlace
import app.stow.ui.theme.StowTheme
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/** Keeps lines and fields a readable width in a wide window. */
internal val PAGE_WIDTH = 560.dp

/**
 * The helper web app (slice 005 AC-4): asks the server who is signed in, then uses the sign-in link the page was
 * opened with, if any, and shows the sign-in screens or, for a signed-in helper, [HelperFrame] with what [plan]
 * holds. An opened [invitation] waits for the sign-in and then lies in place of the areas (AC-7). New alerts are told
 * of with [notifications] (AC-38).
 * "Now" is the [clock]'s time in [zone], which is the browser's.
 */
@Composable
fun HelperApp(
    session: HelperSession,
    links: OpenedLinks,
    plan: HelperPlanHolder,
    invitation: HelperInvitation,
    connection: HelperConnection,
    sender: HelperActionSender,
    notifications: BrowserNotifications,
    clock: Clock,
    zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    val state by session.state.collectAsState()
    val openedToken by links.token.collectAsState()
    val signedIn = state is HelperState.SignedIn
    val isKnown = signedIn || state == HelperState.SignedOut
    // A fresh flow after every sign-out, so the sign-in screen starts at the email step again.
    val signIn =
        remember(session, signedIn) {
            SignInFlow(
                requestLink = session::requestLink,
                redeem = { token, nickname -> session.redeem(token, nickname) },
                isSignedIn = { session.state.value is HelperState.SignedIn },
                readToken = HelperLink::token,
            )
        }
    // Not the scope of the page with "try again": that page goes away while the server is asked.
    val scope = rememberCoroutineScope()
    LaunchedEffect(session) { session.restore() }
    LaunchedEffect(plan) { plan.start(this) }
    LaunchedEffect(invitation) { invitation.start(this) }
    val opensAttention = tellNews(session, plan, notifications)
    LaunchedEffect(openedToken, isKnown) {
        // Not before the server has answered: the link waits while the server cannot be reached.
        if (isKnown && openedToken != null) signIn.redeemOpened(links)
    }

    StowTheme {
        Surface(Modifier.fillMaxSize()) {
            when (val shown = state) {
                HelperState.Checking -> {
                    QuietScreen(Res.string.helper_checking)
                }

                HelperState.Unreachable -> {
                    NarrowPage { UnreachablePage(onRetry = { scope.launch { session.restore() } }) }
                }

                HelperState.SignedOut -> {
                    if (openedToken == null) {
                        NarrowPage { SignInPage(signIn, invitation) }
                    } else {
                        QuietScreen(Res.string.helper_checking)
                    }
                }

                is HelperState.SignedIn -> {
                    // Another account starts afresh.
                    key(shown.account) {
                        val nickname = shown.account.nickname
                        SignedInPage(
                            nickname,
                            session,
                            plan,
                            invitation,
                            connection,
                            sender,
                            notifications,
                            opensAttention,
                            clock,
                            zone,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NarrowPage(content: @Composable () -> Unit) {
    Box(contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = PAGE_WIDTH)) { content() }
    }
}

/** The sign-in screens, with a line above them while an invitation waits for the sign-in (AC-7). */
@Composable
private fun SignInPage(
    signIn: SignInFlow,
    invitation: HelperInvitation,
) {
    val invited by invitation.state.collectAsState()
    Column {
        if (invited != InvitationState.None) {
            Text(
                stringResource(Res.string.helper_invitation_sign_in),
                Modifier
                    .padding(start = 24.dp, top = 24.dp, end = 24.dp)
                    .testTag(HelperTags.INVITE_SIGN_IN)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        SignInRoot(signIn, SignInPlace.WEB)
    }
}

/** The server did not answer when the page opened: says so instead of asking for a sign-in. */
@Composable
private fun UnreachablePage(onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Problem(Res.string.sign_in_problem_try_later)
        Button(onClick = onRetry, modifier = Modifier.testTag(HelperTags.RETRY)) {
            Text(stringResource(Res.string.helper_try_again))
        }
    }
}

/** What went wrong, read out by screen readers when it appears. */
@Composable
internal fun Problem(
    words: StringResource,
    modifier: Modifier = Modifier,
    tag: String = HelperTags.PROBLEM,
) {
    Text(
        stringResource(words),
        modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
    )
}
