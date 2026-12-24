package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.api.helper.HelperProposalsResponse
import app.stow.api.helper.ProposalDto
import app.stow.server.actions.ActionService
import app.stow.server.actions.Checked
import app.stow.server.db.Accounts
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.store.TaskStore
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

/**
 * The user's side of "Ask me first" (spec 005 AC-13): the choice, and the
 * tasks that wait for their answer. The helper's side is in [ActingHelper].
 *
 * Whatever the helper may do now, and also during a pause, the user can answer
 * what waits. The proposals go with the connection.
 */
class HelperProposals(
    private val database: Database,
    private val tasks: TaskStore,
    private val actions: ActionService,
) {
    /**
     * [userId] is asked first from now on, or no longer; what waits stays as
     * it is. False, and nothing changes, without a settled connection.
     */
    fun askFirst(
        userId: Long,
        active: Boolean,
    ): Boolean =
        changing(database) {
            val connection = lockSettled(HelperConnectionsTable.accountId eq userId)
            if (connection != null) {
                HelperConnectionsTable.update({ HelperConnectionsTable.id eq connection.id }) { it[askFirst] = active }
            }
            connection != null
        }

    /** What waits for [userId], oldest first; nothing without a connection. */
    fun of(userId: Long): HelperProposalsResponse =
        transaction(database) {
            val connection = findConnection(HelperConnectionsTable.accountId eq userId)
            HelperProposalsResponse(connection?.let(::waitingIn).orEmpty())
        }

    private fun waitingIn(connection: HelperConnection): List<ProposalDto> {
        val nickname =
            Accounts
                .select(Accounts.nickname)
                .where { Accounts.id eq connection.helperId }
                .single()[Accounts.nickname]
        return HelperProposalRows.of(connection.id).map { ProposalDto(it.id, nickname, it.madeAt, it.task) }
    }

    /**
     * [userId] approves the proposal [proposalId], which adds the task as if
     * the helper did it now, or declines it. False when no such proposal waits
     * for them (any more): of two answers at once only the first finds it.
     *
     * An approved task whose id the user has used for another task meanwhile
     * cannot be added. It then stays waiting, so that it does not disappear
     * without being in the plan; the user can still decline it.
     */
    fun answer(
        userId: Long,
        proposalId: Long,
        approve: Boolean,
    ): Boolean {
        val connection =
            transaction(database) { findConnection(HelperConnectionsTable.accountId eq userId) } ?: return false
        return if (approve) approve(connection, proposalId) else decline(connection, proposalId)
    }

    private fun approve(
        connection: HelperConnection,
        proposalId: Long,
    ): Boolean =
        actions.applyApproved(ActingHelper(connection, tasks)) {
            // Null too when the connection has ended since it was read.
            val current = lockSettled(HelperConnectionsTable.id eq connection.id)
            val proposal = current?.let { HelperProposalRows.find(it.id, proposalId) }
            when {
                proposal == null -> {
                    null
                }

                wasUsed(connection.userId, proposal.task.id) -> {
                    Checked.Refused(RejectReason.NOT_APPLICABLE)
                }

                else -> {
                    HelperProposalRows.delete(connection.id, proposalId)
                    // The helper's own action has its result already, so this one needs no id.
                    Checked.Allowed(Action.AddTask("", proposal.task))
                }
            }
        } != null

    private fun decline(
        connection: HelperConnection,
        proposalId: Long,
    ): Boolean =
        changing(database) {
            lockAccounts(connection.userId, connection.helperId) &&
                lockSettled(HelperConnectionsTable.id eq connection.id) != null &&
                HelperProposalRows.delete(connection.id, proposalId)
        }
}
