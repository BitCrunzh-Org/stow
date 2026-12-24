package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.ResultResponse
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.OfferResponse
import app.stow.api.helper.PausedResponse
import app.stow.client.net.ApiResult
import app.stow.domain.helper.Permission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val SIX_DIGITS = Regex("[0-9]{6}")

/** Where the helper is with an invitation they have opened (slice 005 AC-7, AC-8). */
sealed interface InvitationState {
    data object None : InvitationState

    /** The code is asked for; [problem] is what was wrong with the last one. */
    data class EnterCode(
        val problem: CodeProblem?,
    ) : InvitationState

    /** The code was right. [unanswered] when the helper's answer may not have reached the server. */
    data class Offer(
        val nickname: String,
        val permissions: Set<Permission>,
        val unanswered: Boolean,
    ) : InvitationState

    /** The invitation cannot be used. */
    data class Closed(
        val reason: InvitationRefusal,
    ) : InvitationState
}

enum class CodeProblem {
    /** Not sent to the server, so it does not count as a try. */
    NOT_SIX_DIGITS,
    WRONG_CODE,

    /** The server gave no useful answer. */
    TRY_LATER,
}

/** Why an invitation cannot be used; the last three say what is in the way without naming anyone (AC-9). */
enum class InvitationRefusal {
    /** Expired, used, cancelled, ended by wrong codes or unknown. */
    NOT_VALID,
    OWN_HELPER,
    USER_HAS_HELPER,
    HELPER_HAS_USER,
}

/**
 * An invitation from its link to the helper's answer (slice 005 AC-7 to AC-9). Its token is held in memory only,
 * and dropped when the account it was opened with is no longer signed in (AC-5). One opened before signing in waits
 * for the sign-in.
 *
 * One request about an invitation is sent at a time; what is tapped meanwhile is ignored. After an answer the
 * state is [InvitationState.None] and [plan] says how it is.
 */
class HelperInvitation(
    private val api: HelperApi,
    private val session: HelperSession,
    private val plan: HelperPlanHolder,
) {
    private val mutableState = MutableStateFlow<InvitationState>(InvitationState.None)
    val state: StateFlow<InvitationState> = mutableState.asStateFlow()

    /** The opened invitation. A late answer about one that is no longer this one does not change the state. */
    private var opened: Opened? = null

    /** Follows the session until the returned job is cancelled. */
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            session.state.map(::accountOf).collect { account ->
                val invitation = opened ?: return@collect
                if (invitation.account == null) invitation.account = account
                if (invitation.account != account) close()
            }
        }

    /** Opens the invitation with the [token] of its link, in place of any other. */
    fun open(token: String) {
        opened = Opened(token, accountOf(session.state.value))
        mutableState.value = InvitationState.EnterCode(problem = null)
    }

    /** Puts the invitation away without an answer. */
    fun close() {
        opened = null
        mutableState.value = InvitationState.None
    }

    /** Tries the [code] the user gave beside the link; spaces in it do not matter. */
    suspend fun enterCode(code: String) {
        val invitation = opened
        if (invitation == null || !invitation.isReady || state.value !is InvitationState.EnterCode) return
        val digits = code.filterNot { it.isWhitespace() }
        if (SIX_DIGITS.matches(digits)) {
            send(invitation) {
                val result = api.openInvitation(invitation.token, digits)
                if (result is ApiResult.Ok) invitation.offer = result.value
                settle(invitation, stateAfterCode(result))
            }
        } else {
            mutableState.value = InvitationState.EnterCode(CodeProblem.NOT_SIX_DIGITS)
        }
    }

    /** Accepts the offer as it is. */
    suspend fun accept() = answer(permissions = null)

    /**
     * Asks for [permissions] instead of those offered, always with [Permission.SEE_PLAN], and then waits for the
     * user. Asking for exactly the offer accepts it.
     */
    suspend fun ask(permissions: Set<Permission>) = answer(permissions + Permission.SEE_PLAN)

    private suspend fun answer(permissions: Set<Permission>?) {
        val invitation = opened
        val offer = invitation?.offer
        if (offer == null || !invitation.isReady || state.value !is InvitationState.Offer) return
        val asked = permissions?.takeIf { it != offer.permissions.toSet() }
        send(invitation) {
            val result = answerOffer(offer, asked)
            val answer = (result as? ApiResult.Ok)?.value
            if (answer is HelperConnectionAnswer.Now) plan.take(answer.connection)
            settle(invitation, stateAfterAnswer(offer, result))
        }
    }

    /**
     * An invitation that is no longer valid may be so because an earlier answer did reach the server. So the
     * connection is asked for, and is the answer when there is one.
     */
    private suspend fun answerOffer(
        offer: OfferResponse,
        asked: Set<Permission>?,
    ): ApiResult<HelperConnectionAnswer> {
        val result = api.answerOffer(offer.invitationId, asked)
        if (result != ApiResult.Rejected(ResultResponse.INVALID_INVITATION)) return result
        val connection = api.connection()
        val answer = (connection as? ApiResult.Ok)?.value
        val unused = answer is HelperConnectionAnswer.Now && answer.connection.state == ConnectionState.NONE
        return if (unused) result else connection
    }

    /** Sends in turn with sign-in and sign-out, unless the invitation was put away while waiting for the turn. */
    private suspend fun send(
        invitation: Opened,
        request: suspend () -> Unit,
    ) {
        val account = invitation.account ?: return
        invitation.sending = true
        try {
            session.whileSignedInAs(account) { if (opened === invitation) request() }
        } finally {
            invitation.sending = false
        }
    }

    /** [next] is [InvitationState.None] when the invitation is done with; [plan] then asks at once how it is. */
    private fun settle(
        invitation: Opened,
        next: InvitationState,
    ) {
        if (next == InvitationState.None) plan.reload()
        if (opened !== invitation) return
        if (next == InvitationState.None) opened = null
        mutableState.value = next
    }

    /** Not a data class, so the token does not show when it is printed (AC-45). */
    private class Opened(
        val token: String,
        /** Who it is for; null until somebody has signed in. */
        var account: AccountDto?,
    ) {
        var offer: OfferResponse? = null
        var sending = false

        val isReady get() = account != null && !sending
    }
}

private fun accountOf(state: HelperState): AccountDto? = (state as? HelperState.SignedIn)?.account

private fun offerState(
    offer: OfferResponse,
    unanswered: Boolean,
) = InvitationState.Offer(offer.nickname, offer.permissions.toSet(), unanswered)

private fun stateAfterCode(result: ApiResult<OfferResponse>): InvitationState =
    when (result) {
        is ApiResult.Ok -> offerState(result.value, unanswered = false)
        ApiResult.Rejected(PausedResponse.PAUSED) -> InvitationState.None
        ApiResult.Rejected(ResultResponse.WRONG_CODE) -> InvitationState.EnterCode(CodeProblem.WRONG_CODE)
        else -> closedBy(result) ?: InvitationState.EnterCode(CodeProblem.TRY_LATER)
    }

private fun stateAfterAnswer(
    offer: OfferResponse,
    result: ApiResult<HelperConnectionAnswer>,
): InvitationState =
    when (result) {
        is ApiResult.Ok -> InvitationState.None
        else -> closedBy(result) ?: offerState(offer, unanswered = true)
    }

private fun closedBy(result: ApiResult<*>): InvitationState? = refusalIn(result)?.let(InvitationState::Closed)

private fun refusalIn(result: ApiResult<*>): InvitationRefusal? =
    when ((result as? ApiResult.Rejected)?.code) {
        ResultResponse.INVALID_INVITATION -> InvitationRefusal.NOT_VALID
        ResultResponse.OWN_HELPER -> InvitationRefusal.OWN_HELPER
        ResultResponse.USER_HAS_HELPER -> InvitationRefusal.USER_HAS_HELPER
        ResultResponse.HELPER_HAS_USER -> InvitationRefusal.HELPER_HAS_USER
        else -> null
    }
