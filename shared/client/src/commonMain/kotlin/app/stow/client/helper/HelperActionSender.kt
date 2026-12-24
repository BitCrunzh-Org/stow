package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.RejectReason
import app.stow.api.ResultResponse
import app.stow.api.helper.AlertSettingsDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.PausedResponse
import app.stow.client.net.ApiResult
import app.stow.client.sync.withClientActionId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** What came of what the helper did. */
sealed interface HelperSendResult {
    /** The server has done all of it. */
    data object Done : HelperSendResult

    /** The server has taken all of it, and a task that was added waits for the user to approve it (AC-13). */
    data object Proposed : HelperSendResult

    /** The server refused an action; [reason] is that of the first one. Others sent with it may be done. */
    data class Refused(
        val reason: RejectReason,
    ) : HelperSendResult

    /** Nobody knows whether it arrived. Sending the same again is safe. */
    data object NoAnswer : HelperSendResult

    /** Paused, not connected or not signed in; nothing is done. */
    data object NoAccess : HelperSendResult

    /** What was to be changed in the settings is no longer there; nothing is sent. */
    data object Outdated : HelperSendResult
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

    /** Settings are sent whole, so the next change waits until the one before is in the plan it is put onto. */
    private val changingSettings = Mutex()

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
        val hasNoAccess = answer.hasNoAccess()
        if (hasNoAccess) plan.reload()
        return when {
            hasNoAccess -> HelperPreviewResult.NoAccess
            answer is ApiResult.Ok -> HelperPreviewResult.Preview(answer.value)
            else -> HelperPreviewResult.NoAnswer
        }
    }

    /**
     * Marks what [handled] names in Attention (AC-23, AC-36), and then asks for the plan. Sending the same again is
     * safe, so it needs no id.
     */
    suspend fun markHandled(handled: HandledRequest): HelperSendResult = sendWithoutId { api.markHandled(handled) }

    /** Sends a [request] that is not an action, and then asks for the plan. */
    private suspend fun sendWithoutId(request: suspend () -> ApiResult<Unit>): HelperSendResult {
        val account = (session.state.value as? HelperState.SignedIn)?.account ?: return HelperSendResult.NoAccess
        val answer = session.whileSignedInAs(account) { request() }
        plan.reload()
        return answer?.let { resultOf(it) { HelperSendResult.Done } } ?: HelperSendResult.NoAccess
    }

    /**
     * Puts [change] onto the settings as they are now and sends them (AC-33, AC-37). The plan is asked for first, as
     * settings have no version and an older one would undo what has been changed since.
     */
    suspend fun sendSettings(change: HelperSettingsChange): HelperSendResult =
        changingSettings.withLock {
            val account = (session.state.value as? HelperState.SignedIn)?.account
            val answer = account?.let { session.whileSignedInAs(it) { api.plan(etag = null) } }
            val now = ((answer as? ApiResult.Ok)?.value as? HelperPlanAnswer.New)?.plan
            if (now != null) {
                sendOnto(now, change)
            } else {
                plan.reload()
                // The server answers without a plan when there is none for this helper now.
                val isWithoutPlan = answer.hasNoAccess() || answer is ApiResult.Ok
                if (isWithoutPlan) HelperSendResult.NoAccess else HelperSendResult.NoAnswer
            }
        }

    /** Sends the settings of the plan [now] with [change]: the user's as the phone's own actions. */
    private suspend fun sendOnto(
        now: HelperPlan,
        change: HelperSettingsChange,
    ): HelperSendResult =
        when (change) {
            is HelperSettingsChange.OfPlan -> {
                sendChanged(now.planSettings, change::onto) { Action.UpdatePlanSettings("", it) }
            }

            is HelperSettingsChange.Views -> {
                sendChanged(now.viewSettings, change::onto) { Action.UpdateViewSettings("", it) }
            }

            is HelperSettingsChange.Reminders -> {
                sendChanged(now.reminderSettings, change::onto) { Action.UpdateReminderSettings("", it) }
            }

            is HelperSettingsChange.Alerts -> {
                sendAlerts(now.alertSettings, change)
            }
        }

    /** The helper's own settings are not an action. [settings] is null when the helper gets no alerts now. */
    private suspend fun sendAlerts(
        settings: AlertSettingsDto?,
        change: HelperSettingsChange.Alerts,
    ): HelperSendResult {
        val changed = settings?.let(change::onto)
        if (changed != null && changed != settings) return sendWithoutId { api.setAlerts(changed) }
        plan.reload()
        return if (changed == null) HelperSendResult.NoAccess else HelperSendResult.Done
    }

    private suspend fun <T : Any> sendChanged(
        settings: T?,
        change: (T) -> T?,
        action: (T) -> Action,
    ): HelperSendResult {
        val changed = settings?.let(change)
        val unsent =
            when {
                settings == null -> HelperSendResult.NoAccess
                changed == null -> HelperSendResult.Outdated
                changed == settings -> HelperSendResult.Done
                else -> return send(listOf(action(changed)))
            }
        // An earlier try did arrive, so its id must not be used for the same settings another time.
        if (unsent == HelperSendResult.Done) unanswered = null
        plan.reload()
        return unsent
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
        val result =
            resultOf(api.act(withIds)) { answer ->
                val refused = answer.results.firstNotNullOfOrNull { it as? ActionResult.Rejected }
                when {
                    refused != null -> HelperSendResult.Refused(refused.reason)
                    answer.results.any { it is ActionResult.Proposed } -> HelperSendResult.Proposed
                    else -> HelperSendResult.Done
                }
            }
        if (result != HelperSendResult.NoAnswer) unanswered = null
        return result
    }

    private data class Batch(
        val account: AccountDto,
        val actions: List<Action>,
    )
}

/** The server did not take the request as it was. */
private val NOT_TAKEN = HelperSendResult.Refused(RejectReason.NOT_APPLICABLE)

private val NO_ACCESS = setOf(PausedResponse.PAUSED, ResultResponse.NOT_CONNECTED, ResultResponse.NOT_ALLOWED)

private fun ApiResult<*>?.hasNoAccess(): Boolean =
    this == null || this == ApiResult.Unauthorized || (this is ApiResult.Rejected && code in NO_ACCESS)

@OptIn(ExperimentalUuidApi::class)
private fun withId(action: Action): Action =
    if (action.clientActionId.isBlank()) action.withClientActionId(Uuid.random().toString()) else action

private fun <T> resultOf(
    answer: ApiResult<T>,
    whenTaken: (T) -> HelperSendResult,
): HelperSendResult =
    when (answer) {
        is ApiResult.Ok -> {
            whenTaken(answer.value)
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
