package app.stow.client.helpers

import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.InvitationResponse
import app.stow.api.helper.OpenInvitationDto
import app.stow.api.helper.ProposalDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Duration.Companion.milliseconds

/**
 * What the Helpers page shows, and Today of the proposals; nothing when signed out. The link and code in [made] are
 * not printed (AC-45).
 */
data class HelpersState(
    /** The server's last answer; null before the first. */
    val now: HelpersResponse?,
    /** The link and code, while the invitation made here is the open one. They are gone after a restart. */
    val made: InvitationResponse?,
    /** Why the last thing was not done. */
    val problem: HelpersProblem?,
    /** The tasks of the helper that wait for the user's yes, oldest first (AC-13). */
    val proposals: List<ProposalDto> = emptyList(),
    /** Why the last answer to a proposal was not done. */
    val proposalProblem: ProposalProblem? = null,
)

enum class HelpersProblem {
    /** No usable answer from the server. */
    NO_CONTACT,

    /** What the user saw was no longer so; [HelpersState.now] has been asked for again. */
    OUT_OF_DATE,
}

/** The server's database rounds the end of an invitation, but the answer that made it does not. */
private val SAME_END = 1.milliseconds

private val NOTHING = HelpersState(now = null, made = null, problem = null)

/** Holds the [HelpersState] of one session, in memory only: the link and code are never stored (AC-45). */
internal class HelpersMemory(
    private val sessionNumber: StateFlow<Long>,
) {
    private val mutableState = MutableStateFlow(NOTHING)
    val state: StateFlow<HelpersState> = mutableState.asStateFlow()

    private var shownFor = sessionNumber.value

    suspend fun followSession() {
        sessionNumber.collect { session() }
    }

    /** The number of the session now. What was held for another one is dropped first. */
    fun session(): Long {
        val number = sessionNumber.value
        if (number != shownFor) {
            shownFor = number
            mutableState.value = NOTHING
        }
        return number
    }

    /** Shows [state], unless it was asked for in another session than the one now. */
    fun show(
        session: Long,
        state: HelpersState,
    ) {
        if (session == session()) mutableState.value = state
    }

    /**
     * The state with the server's answer [now]. The link and code stay only while their invitation is open, and the
     * proposals only while there is a settled helper.
     */
    fun with(
        now: HelpersResponse,
        problem: HelpersProblem? = null,
    ): HelpersState {
        val next = state.value.copy(now = now, made = state.value.made?.takeIf { it.isOpenIn(now) }, problem = problem)
        return if (next.hasSettledHelper) next else next.withProposals(emptyList())
    }

    /** The state once the server has [made] an invitation, which it does only for a user without a helper. */
    fun withInvitation(
        made: InvitationResponse,
        offer: OpenInvitationDto,
    ): HelpersState {
        val before = state.value.now
        val now = HelpersResponse(invitation = offer, helper = null, ended = before?.ended.orEmpty())
        return HelpersState(now, made, problem = null)
    }

    /** The state once the invitation is cancelled, when the server could not be asked how it is after that. */
    fun withoutInvitation() = HelpersState(state.value.now?.copy(invitation = null), made = null, problem = null)

    /** The state once the helper is removed, when the server could not be asked how it is after that. */
    fun withoutHelper(): HelpersState {
        val now = state.value.now?.copy(helper = null)
        return state.value.copy(now = now, problem = null).withProposals(emptyList())
    }

    /** The state once the note [noteId] is confirmed, when the server could not be asked how it is after that. */
    fun withoutNote(noteId: Long): HelpersState {
        val now = state.value.now
        return state.value.copy(now = now?.copy(ended = now.ended.filter { it.id != noteId }), problem = null)
    }

    fun withoutContact() = state.value.copy(problem = HelpersProblem.NO_CONTACT)

    private fun InvitationResponse.isOpenIn(now: HelpersResponse): Boolean {
        val open = now.invitation ?: return false
        return (open.expiresAt - expiresAt).absoluteValue < SAME_END
    }
}
