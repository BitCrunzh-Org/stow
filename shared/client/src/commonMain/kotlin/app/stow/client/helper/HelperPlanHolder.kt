package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.ResultResponse
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperConnectionResponse
import app.stow.client.net.ApiResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How often the plan is asked for while the page is shown (AC-21). */
private val POLL_INTERVAL: Duration = 1.minutes

/**
 * Gets the helper's plan and holds it in memory only (slice 005 AC-21, AC-5; plan 005 "The helper's data").
 *
 * One coroutine asks, so there is never more than one round at a time. It asks when somebody signs in, then once
 * per [POLL_INTERVAL] while the page is shown, and at once after [reload] and [onShown]. Those are signals on a
 * conflated channel: any number of them during a round give one more round after it.
 *
 * The plan is dropped when the server refuses it and when the signed-in account changes.
 */
class HelperPlanHolder(
    private val api: HelperApi,
    private val session: HelperSession,
    private val clock: Clock,
) {
    private val mutableState = MutableStateFlow<HelperPlanState>(HelperPlanState.Loading)
    val state: StateFlow<HelperPlanState> = mutableState.asStateFlow()

    private val pageShown = MutableStateFlow(true)
    private val triggers = Channel<Unit>(Channel.CONFLATED)

    /** The `ETag` of the plan in [state]; null whenever no plan is shown. */
    private var etag: String? = null

    /** Follows the session until the returned job is cancelled. */
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            session.state
                .map { (it as? HelperState.SignedIn)?.account }
                .distinctUntilChanged()
                .collectLatest { account ->
                    showWithoutPlan(HelperPlanState.Loading)
                    if (account != null) keepAsking(account)
                }
        }

    /** The page can be seen again: asks at once. */
    fun onShown() {
        pageShown.value = true
        triggers.trySend(Unit)
    }

    /** The page is in the background: nothing is asked for until [onShown]. */
    fun onHidden() {
        pageShown.value = false
    }

    /** Asks at once, after the helper's own action. */
    fun reload() {
        triggers.trySend(Unit)
    }

    private suspend fun keepAsking(account: AccountDto) {
        while (true) {
            pageShown.first { it }
            // The round that starts now covers every signal before it; one that comes during it is kept.
            triggers.tryReceive()
            askOnce(account)
            withTimeoutOrNull(POLL_INTERVAL) { triggers.receive() }
        }
    }

    /**
     * One round: the connection, then the plan. Each takes its own turn with sign-in and sign-out, so those wait
     * for one request at most. An [account] that is no longer signed in ends the round.
     */
    private suspend fun askOnce(account: AccountDto) {
        val connection = session.whileSignedInAs(account) { api.connection() } ?: return
        when {
            connection !is ApiResult.Ok -> {
                showFailure(connection)
            }

            connection.value.state != ConnectionState.CONNECTED -> {
                val waiting = connection.value.state == ConnectionState.WAITING
                showWithoutPlan(HelperPlanState.NotConnected(waiting))
            }

            else -> {
                val answer = session.whileSignedInAs(account) { api.plan(etag) } ?: return
                if (answer is ApiResult.Ok) showAnswer(connection.value, answer.value) else showFailure(answer)
            }
        }
    }

    private fun showAnswer(
        connection: HelperConnectionResponse,
        answer: HelperPlanAnswer,
    ) {
        when (answer) {
            is HelperPlanAnswer.New -> {
                etag = answer.etag
                mutableState.value =
                    HelperPlanState.Shown(connection, answer.plan, fetchedAt = clock.now(), unreachable = false)
            }

            HelperPlanAnswer.Unchanged -> {
                val held = state.value as? HelperPlanState.Shown
                if (held == null) {
                    showUnreachable()
                } else {
                    mutableState.value =
                        held.copy(connection = connection, fetchedAt = clock.now(), unreachable = false)
                }
            }

            is HelperPlanAnswer.Paused -> {
                showWithoutPlan(HelperPlanState.Paused(answer.until))
            }
        }
    }

    /** [result] is not an [ApiResult.Ok]. A code this version does not know is no answer about the plan. */
    private fun showFailure(result: ApiResult<*>) {
        when (result) {
            ApiResult.Unauthorized -> showWithoutPlan(HelperPlanState.Loading)
            ApiResult.Rejected(ResultResponse.NOT_CONNECTED) -> showWithoutPlan(HelperPlanState.NotConnected(false))
            ApiResult.Rejected(ResultResponse.NOT_ALLOWED) -> showWithoutPlan(HelperPlanState.NotAllowed)
            else -> showUnreachable()
        }
    }

    private fun showUnreachable() {
        val held = state.value as? HelperPlanState.Shown
        mutableState.value = held?.copy(unreachable = true) ?: HelperPlanState.Unreachable
    }

    /** Drops the plan and its `ETag`, so the next one is asked for in full. */
    private fun showWithoutPlan(state: HelperPlanState) {
        etag = null
        mutableState.value = state
    }
}
