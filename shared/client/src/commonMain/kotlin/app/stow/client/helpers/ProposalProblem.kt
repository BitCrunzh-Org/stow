package app.stow.client.helpers

import app.stow.api.helper.ProposalDto

/** Why the last answer to the proposal [proposalId] was not done (slice 005 AC-13). */
data class ProposalProblem(
    val proposalId: Long,
    val reason: Reason,
) {
    enum class Reason {
        /** No usable answer from the server. */
        NO_CONTACT,

        /** Approved, but the task could not come into the plan; it still waits. */
        NOT_ADDED,
    }
}

/** Only a settled helper has proposals. */
internal val HelpersState.hasSettledHelper: Boolean
    get() = now?.helper?.waiting == false

/**
 * The state once the server has said which [proposals] wait. That one could not be added is said for as long as it
 * waits; that there was no contact is no longer so.
 */
internal fun HelpersState.withProposals(proposals: List<ProposalDto>): HelpersState {
    val problem =
        proposalProblem?.takeIf { problem ->
            problem.reason == ProposalProblem.Reason.NOT_ADDED && proposals.any { it.id == problem.proposalId }
        }
    return copy(proposals = proposals, proposalProblem = problem)
}

/** The state once [proposalId] no longer waits, when the server could not be asked which others do. */
internal fun HelpersState.withoutProposal(proposalId: Long): HelpersState {
    val left = proposals.filter { it.id != proposalId }
    return withProposals(left)
}
