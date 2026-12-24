package app.stow.client.helper

import app.stow.api.ResultResponse
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperConnectionResponse
import app.stow.client.net.ApiResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

/** What [HelperPlanHolder] holds, and what each answer of the server does to it (slice 005 AC-15, AC-16, AC-21). */
internal class HelperPlanMemory(
    private val clock: Clock,
) {
    private val mutableState = MutableStateFlow<HelperPlanState>(HelperPlanState.Loading)
    val state: StateFlow<HelperPlanState> = mutableState.asStateFlow()

    private val mutableConnection = MutableStateFlow<HelperConnectionResponse?>(null)
    val connection: StateFlow<HelperConnectionResponse?> = mutableConnection.asStateFlow()

    /** The `ETag` of the plan in [state]; null whenever no plan is shown. */
    var etag: String? = null
        private set

    /** Forgets everything: another account, or none, is signed in. */
    fun clear() = showWithoutPlan(HelperPlanState.Loading, connection = null)

    /** Returns whether there is a plan to ask for. */
    fun showConnectionAnswer(result: ApiResult<HelperConnectionAnswer>): Boolean {
        val answer = (result as? ApiResult.Ok)?.value
        when (answer) {
            is HelperConnectionAnswer.Now -> take(answer.connection)
            is HelperConnectionAnswer.Paused -> showWithoutPlan(HelperPlanState.Paused(answer.until), connection = null)
            null -> showFailure(result)
        }
        return answer is HelperConnectionAnswer.Now && answer.connection.state == ConnectionState.CONNECTED
    }

    /** The server says the connection is [now]. */
    fun take(now: HelperConnectionResponse) {
        val held = state.value
        when {
            now.state != ConnectionState.CONNECTED -> {
                val waiting = now.state == ConnectionState.WAITING
                showWithoutPlan(HelperPlanState.NotConnected(waiting), now)
            }

            held is HelperPlanState.Shown -> {
                mutableConnection.value = now
                mutableState.value = held.copy(connection = now)
            }

            // No longer so, and the plan is on its way.
            held is HelperPlanState.NotConnected || held is HelperPlanState.Paused -> {
                showWithoutPlan(HelperPlanState.Loading, now)
            }

            else -> {
                mutableConnection.value = now
            }
        }
    }

    fun showPlanAnswer(result: ApiResult<HelperPlanAnswer>) {
        when (val answer = (result as? ApiResult.Ok)?.value) {
            is HelperPlanAnswer.New -> showPlan(answer)
            HelperPlanAnswer.Unchanged -> confirmPlan()
            is HelperPlanAnswer.Paused -> showWithoutPlan(HelperPlanState.Paused(answer.until), connection = null)
            null -> showFailure(result)
        }
    }

    private fun showPlan(answer: HelperPlanAnswer.New) {
        // Null only when the helper has left since the connection was asked for.
        val now = connection.value ?: return
        etag = answer.etag
        mutableState.value = HelperPlanState.Shown(now, answer.plan, fetchedAt = clock.now(), unreachable = false)
    }

    private fun confirmPlan() {
        val held = state.value as? HelperPlanState.Shown
        if (held == null) {
            showUnreachable()
        } else {
            mutableState.value = held.copy(fetchedAt = clock.now(), unreachable = false)
        }
    }

    /** [result] is not an [ApiResult.Ok]. A code this version does not know is no answer about the plan. */
    private fun showFailure(result: ApiResult<*>) {
        when (result) {
            ApiResult.Unauthorized -> {
                clear()
            }

            // It ended after the connection was asked for; the next round has the note about it.
            ApiResult.Rejected(ResultResponse.NOT_CONNECTED) -> {
                showWithoutPlan(HelperPlanState.NotConnected(waiting = false), connection = null)
            }

            ApiResult.Rejected(ResultResponse.NOT_ALLOWED) -> {
                showWithoutPlan(HelperPlanState.NotAllowed, connection.value)
            }

            else -> {
                showUnreachable()
            }
        }
    }

    private fun showUnreachable() {
        val held = state.value as? HelperPlanState.Shown
        mutableState.value = held?.copy(unreachable = true) ?: HelperPlanState.Unreachable
    }

    /** Drops the plan and its `ETag`, so the next one is asked for in full. */
    fun showWithoutPlan(
        state: HelperPlanState,
        connection: HelperConnectionResponse?,
    ) {
        etag = null
        mutableConnection.value = connection
        mutableState.value = state
    }
}
