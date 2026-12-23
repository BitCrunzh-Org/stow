package app.stow.server.helper

import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.OpenInvitationDto
import app.stow.api.helper.PermissionRequestDto
import app.stow.server.store.AccountStore

/**
 * How the connection looks to each of the two (spec 005 AC-6, AC-8, AC-11).
 * Of the other account it gives only the nickname, never the email or an id,
 * and nothing of the plan.
 */
class HelperOverview(
    private val accounts: AccountStore,
    private val invitations: HelperInvitations,
    private val connections: HelperConnections,
) {
    /** What [userId] sees: their open invitation and their helper. */
    fun forUser(userId: Long): HelpersResponse {
        val invitation = invitations.open(userId)
        val connection = connections.ofUser(userId)
        return HelpersResponse(
            invitation = invitation?.let { OpenInvitationDto(it.permissions.sorted(), it.expiresAt) },
            helper = connection?.let(::helperOf),
        )
    }

    /** What [helperId] sees: whether they are connected, and what they may do. */
    fun forHelper(helperId: Long): HelperConnectionResponse {
        val connection = connections.ofHelper(helperId)
        return HelperConnectionResponse(
            state =
                when (connection?.waiting) {
                    null -> ConnectionState.NONE
                    true -> ConnectionState.WAITING
                    false -> ConnectionState.CONNECTED
                },
            nickname = connection?.let { nicknameOf(it.userId) },
            permissions =
                connection
                    ?.access
                    ?.permissions
                    .orEmpty()
                    .sorted(),
            asked = connection?.asked?.sorted(),
            changed = connection?.changed,
        )
    }

    /** The nickname of [accountId]; empty when the account is deleted at this moment. */
    fun nicknameOf(accountId: Long): String = accounts.get(accountId)?.nickname.orEmpty()

    private fun helperOf(connection: HelperConnection): ConnectedHelperDto {
        val id = connection.requestId
        val asked = connection.asked
        return ConnectedHelperDto(
            nickname = nicknameOf(connection.helperId),
            waiting = connection.waiting,
            permissions = (connection.offered ?: connection.access.permissions).sorted(),
            request = if (id == null || asked == null) null else PermissionRequestDto(id, asked.sorted()),
        )
    }
}
