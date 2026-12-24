package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.helper.HelperConnectionResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How often the plan is asked for (AC-21). */
private val POLL_INTERVAL: Duration = 1.minutes

/** One time that [account] is signed in: not equal to a later one, also of the same account. */
internal class PlanSignIn(
    val account: AccountDto,
)

/**
 * Gets the helper's plan and holds it in memory only (slice 005 AC-21, AC-5; plan 005 "The helper's data").
 *
 * One coroutine asks, so there is never more than one round at a time. It asks when somebody signs in, then once
 * per [POLL_INTERVAL], and at once after [reload] and [onShown]. Those are signals on a conflated channel: any number
 * of them during a round give one more round after it.
 *
 * A hidden page asks only while there may be something to tell: when the helper wants browser notifications, by the
 * plan it has, and the browser allows them, by [notifications] (AC-37, AC-38).
 *
 * The plan is dropped when the server refuses it and when the signed-in account changes.
 */
class HelperPlanHolder(
    private val api: HelperApi,
    private val session: HelperSession,
    clock: Clock,
    notifications: StateFlow<NotificationPermission>,
) {
    private val memory = HelperPlanMemory(clock)
    val state: StateFlow<HelperPlanState> = memory.state

    /**
     * The server's last answer about the connection, also when there is none or it waits for the user. Null before
     * the first answer, during a pause, and when nobody is signed in.
     */
    val connection: StateFlow<HelperConnectionResponse?> = memory.connection

    private val pageShown = MutableStateFlow(true)

    /** Each time the page goes into the background; the plan's own signal, see [onHidden]. */
    val hidden: Flow<Unit> = pageShown.filter { !it }.map { }

    private val mayAsk: Flow<Boolean> =
        combine(pageShown, notifications, state) { isShown, permission, held ->
            val wantsNews = (held as? HelperPlanState.Shown)?.plan?.alertSettings?.browser == true
            isShown || (wantsNews && permission == NotificationPermission.ALLOWED)
        }

    /** Whose plan is in [state], if there is one; null while nobody is signed in. */
    internal var signIn: PlanSignIn? = null
        private set

    private val triggers = Channel<Unit>(Channel.CONFLATED)

    /** Follows the session until the returned job is cancelled. */
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            session.state
                .map { (it as? HelperState.SignedIn)?.account }
                .distinctUntilChanged()
                .collectLatest { account ->
                    memory.clear()
                    signIn = account?.let(::PlanSignIn)
                    if (account != null) keepAsking(account) else keepLookingForSignIn()
                }
        }

    /**
     * The page can be seen again: asks at once. While signed out it asks who is signed in, as the link in the mail
     * may have signed in from another tab (AC-7).
     */
    fun onShown() {
        pageShown.value = true
        triggers.trySend(Unit)
    }

    /** The page is in the background: until [onShown] it asks only for what the browser may tell of. */
    fun onHidden() {
        pageShown.value = false
    }

    /** Asks at once, after the helper's own action. */
    fun reload() {
        triggers.trySend(Unit)
    }

    private suspend fun keepLookingForSignIn() {
        while (true) {
            triggers.receive()
            if (session.state.value == HelperState.SignedOut) session.restore()
        }
    }

    private suspend fun keepAsking(account: AccountDto) {
        while (true) {
            mayAsk.first { it }
            // The round that starts now covers every signal before it; one that comes during it is kept.
            triggers.tryReceive()
            askOnce(account)
            withTimeoutOrNull(POLL_INTERVAL) { triggers.receive() }
        }
    }

    /**
     * One round: the connection, then the plan. Each takes its own turn with sign-in and sign-out, so those wait
     * for one request at most, and shows its answer within that turn, so an older answer never replaces a newer one.
     * An [account] that is no longer signed in ends the round.
     */
    private suspend fun askOnce(account: AccountDto) {
        val connected = session.whileSignedInAs(account) { memory.showConnectionAnswer(api.connection()) } ?: false
        if (connected) session.whileSignedInAs(account) { memory.showPlanAnswer(api.plan(memory.etag)) }
    }

    /**
     * Shows how the connection is [now], as the server answered something the helper did. Only inside
     * [HelperSession.whileSignedInAs], as [onLeft].
     */
    internal fun take(now: HelperConnectionResponse) = memory.take(now)

    /** The helper has left: the plan goes before the server is asked again. */
    internal fun onLeft() = memory.showWithoutPlan(HelperPlanState.NotConnected(waiting = false), connection = null)
}
