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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperLink
import app.stow.client.helper.HelperPlanHolder
import app.stow.client.helper.HelperSession
import app.stow.client.helper.HelperState
import app.stow.client.sync.planNow
import app.stow.ui.OpenedLinks
import app.stow.ui.QuietScreen
import app.stow.ui.SignInRoot
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_try_again
import app.stow.ui.resources.sign_in_problem_try_later
import app.stow.ui.signin.SignInFlow
import app.stow.ui.signin.SignInPlace
import app.stow.ui.theme.StowTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Keeps lines and fields a readable width in a wide window. */
private val PAGE_WIDTH = 560.dp

/** How often the time is read again, so that a task whose time has passed shows it. */
private val CLOCK_INTERVAL = 30.seconds

/**
 * The helper web app (slice 005 AC-4): asks the server who is signed in, then uses the sign-in link the page was
 * opened with, if any, and shows the sign-in screens or, for a signed-in helper, [HelperFrame] with what [plan]
 * holds. "Now" is the [clock]'s time in [zone], which is the browser's.
 */
@Composable
fun HelperApp(
    session: HelperSession,
    links: OpenedLinks,
    plan: HelperPlanHolder,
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
                        NarrowPage { SignInRoot(signIn, SignInPlace.WEB) }
                    } else {
                        QuietScreen(Res.string.helper_checking)
                    }
                }

                is HelperState.SignedIn -> {
                    SignedInPage(shown.account.nickname, session, plan, clock, zone)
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

/** The helper view, with its time and Sign out. */
@Composable
private fun SignedInPage(
    nickname: String,
    session: HelperSession,
    plan: HelperPlanHolder,
    clock: Clock,
    zone: () -> TimeZone,
) {
    val scope = rememberCoroutineScope()
    val planState by plan.state.collectAsState()
    var isSigningOut by remember { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    var time by remember { mutableStateOf(clock.now()) }
    // Read again with each answer from the server too, so a new day in the plan is never ahead of the time shown.
    LaunchedEffect(planState) {
        while (true) {
            time = clock.now()
            delay(CLOCK_INTERVAL)
        }
    }

    fun signOut() {
        if (isSigningOut) return
        isSigningOut = true
        hasFailed = false
        scope.launch {
            hasFailed = !session.signOut()
            isSigningOut = false
        }
    }
    val here = zone()
    HelperFrame(planState, planNow(time, settings = null, here), here, nickname, hasFailed, ::signOut)
}

/** What went wrong, read out by screen readers when it appears. */
@Composable
internal fun Problem(words: StringResource) {
    Text(
        stringResource(words),
        Modifier.testTag(HelperTags.PROBLEM).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
    )
}
