package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActionsResponse
import app.stow.api.RejectReason
import app.stow.api.ResultResponse
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.PausedResponse
import app.stow.client.net.ApiResult
import app.stow.client.sync.withClientActionId
import kotlinx.coroutines.CompletableDeferred
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** What came of what the helper did. */
sealed interface HelperSendResult {
    /** The server has done all of it. */
    data object Done : HelperSendResult

    /** The server refused an action; [reason] is that of the first one. Others sent with it may be done. */
    data class Refused(
        val reason: RejectReason,
    ) : HelperSendResult

    /** Nobody knows whether it arrived. Sending the same again is safe. */
    data object NoAnswer : HelperSendResult

    /** Paused, not connected or not signed in; nothing is done. */
    data object NoAccess : HelperSendResult
}

/** What came of asking what a push would do. */
sealed interface HelperPreviewResult {
    data class Preview(
        val preview: HelperPushPreview,
    ) : HelperPreviewResult

    data object NoAnswer : HelperPreviewResult

    /** The helper may not push now, is paused, not connected or not signed in. */
    data object NoAccess : HelperPreviewResult
}

/**
 * Sends what the helper does to the user's plan (slice 005 AC-29), and has [plan] ask again after every try (AC-21).
 *
 * The server keeps the result of each action under its id, refusals too. So the ids are used again only for the very
 * same actions sent right after [HelperSendResult.NoAnswer], which are then done once; all others get new ones. An
 * action that comes with an id keeps it, so that a push can be undone by it (AC-34).
 */
class HelperActionSender(
    private val api: HelperApi,
    private val session: HelperSession,
    private val plan: HelperPlanHolder,
) {
    private val sending = mutableMapOf<Batch, CompletableDeferred<HelperSendResult>>()

    /** The last batch sent and its actions with their ids, until the server has answered it. */
    private var unanswered: Pair<Batch, List<Action>>? = null

    /**
     * Sends [actions], at least one, in one request; those with a blank `clientActionId` get one. The same ones sent
     * again while they are on their way, as by a double tap, are sent once and both get the answer.
     */
    suspend fun send(actions: List<Action>): HelperSendResult {
        require(actions.isNotEmpty()) { "Nothing to send is not the same as done" }
        val account = (session.state.value as? HelperState.SignedIn)?.account ?: return HelperSendResult.NoAccess
        val batch = Batch(account, actions)
        return sending[batch]?.await() ?: sendNow(batch)
    }

    /** What pushing the rest of the user's day would do now (AC-34). Without access [plan] asks again at once. */
    suspend fun pushPreview(): HelperPreviewResult {
        val account = (session.state.value as? HelperState.SignedIn)?.account ?: return HelperPreviewResult.NoAccess
        val answer = session.whileSignedInAs(account) { api.pushPreview() }
        val hasNoAccess =
            answer == null || answer == ApiResult.Unauthorized ||
                (answer is ApiResult.Rejected && answer.code in NO_ACCESS)
        if (hasNoAccess) plan.reload()
        return when {
            hasNoAccess -> HelperPreviewResult.NoAccess
            answer is ApiResult.Ok -> HelperPreviewResult.Preview(answer.value)
            else -> HelperPreviewResult.NoAnswer
        }
    }

    private suspend fun sendNow(batch: Batch): HelperSendResult {
        val answer = CompletableDeferred<HelperSendResult>()
        sending[batch] = answer
        var result: HelperSendResult = HelperSendResult.NoAnswer
        try {
            result = session.whileSignedInAs(batch.account) { ask(batch) } ?: HelperSendResult.NoAccess
        } finally {
            sending -= batch
            answer.complete(result)
        }
        plan.reload()
        return result
    }

    /** Only one of these runs at a time, by [HelperSession.whileSignedInAs]. */
    private suspend fun ask(batch: Batch): HelperSendResult {
        val withIds = unanswered?.takeIf { it.first == batch }?.second ?: batch.actions.map(::withId)
        unanswered = batch to withIds
        val result = resultOf(api.act(withIds))
        if (result != HelperSendResult.NoAnswer) unanswered = null
        return result
    }

    private fun resultOf(answer: ApiResult<ActionsResponse>): HelperSendResult =
        when (answer) {
            is ApiResult.Ok -> {
                val refused = answer.value.results.firstNotNullOfOrNull { it as? ActionResult.Rejected }
                refused?.let { HelperSendResult.Refused(it.reason) } ?: HelperSendResult.Done
            }

            is ApiResult.Rejected -> {
                when (answer.code) {
                    in NO_ACCESS -> HelperSendResult.NoAccess

                    // Not from the server itself.
                    ApiResult.Rejected.UNREADABLE -> HelperSendResult.NoAnswer

                    else -> NOT_TAKEN
                }
            }

            ApiResult.TooLarge -> {
                NOT_TAKEN
            }

            ApiResult.Unauthorized -> {
                HelperSendResult.NoAccess
            }

            ApiResult.NetworkError, ApiResult.ServerError -> {
                HelperSendResult.NoAnswer
            }
        }

    @OptIn(ExperimentalUuidApi::class)
    private fun withId(action: Action) =
        if (action.clientActionId.isBlank()) action.withClientActionId(Uuid.random().toString()) else action

    private data class Batch(
        val account: AccountDto,
        val actions: List<Action>,
    )

    private companion object {
        val NO_ACCESS = setOf(PausedResponse.PAUSED, ResultResponse.NOT_CONNECTED, ResultResponse.NOT_ALLOWED)

        /** The server did not take the request as it was. */
        val NOT_TAKEN = HelperSendResult.Refused(RejectReason.NOT_APPLICABLE)
    }
}
