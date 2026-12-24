package app.stow.server.helper

import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.OpenInvitationDto
import app.stow.api.helper.PermissionRequestDto
import app.stow.server.store.AccountStore
import kotlinx.datetime.LocalDate
import java.time.Clock
import kotlin.time.Instant

/**
 * How the connection looks to each of the two (spec 005 AC-6, AC-8, AC-11,
 * AC-12, AC-14 to AC-16).
 * Of the other account it gives only the nickname, never the email or an id,
 * and nothing of the plan.
 */
class HelperOverview(
    private val accounts: AccountStore,
    private val invitations: HelperInvitations,
    private val connections: HelperConnections,
    private val notes: HelperEndNotes,
    private val clock: Clock,
) {
    /** What [userId] sees: their open invitation, their helper and any helper who has left. */
    fun forUser(userId: Long): HelpersResponse {
        // Before the connection, so no answer has a connection and the note that it has ended.
        val ended = endedFor(userId, ConnectionSide.USER)
        val invitation = invitations.open(userId)
        val connection = connections.ofUser(userId)
        return HelpersResponse(
            invitation = invitation?.let { OpenInvitationDto(it.permissions.sorted(), it.expiresAt) },
            helper = connection?.let(::helperOf),
            ended = ended,
        )
    }

    /** What [helperId] sees: whether they are connected, and what they may do. */
    fun forHelper(helperId: Long): HelperConnectionResponse {
        val ended = endedFor(helperId, ConnectionSide.HELPER)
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
            setupUntil = connection?.let(::setupUntil),
            ended = ended,
        )
    }

    /** The nickname of [accountId]; empty when the account is deleted at this moment. */
    fun nicknameOf(accountId: Long): String = accounts.get(accountId)?.nickname.orEmpty()

    private fun endedFor(
        accountId: Long,
        side: ConnectionSide,
    ): List<EndedConnectionDto> = notes.of(accountId, side).map { EndedConnectionDto(it.id, it.nickname) }

    /** When the setup rights end, while they hold. */
    private fun setupUntil(connection: HelperConnection): Instant? {
        val end = connection.access.setupRightsUntil
        return end?.takeIf { clock.now() < it }
    }

    /** The day the pause ends, while it lasts. */
    private fun pausedUntil(connection: HelperConnection): LocalDate? {
        val end = connection.access.pausedUntil
        return connection.pausedUntilDay.takeIf { end != null && clock.now() < end }
    }

    private fun helperOf(connection: HelperConnection): ConnectedHelperDto {
        val id = connection.requestId
        val asked = connection.asked
        return ConnectedHelperDto(
            nickname = nicknameOf(connection.helperId),
            waiting = connection.waiting,
            permissions = (connection.offered ?: connection.access.permissions).sorted(),
            request = if (id == null || asked == null) null else PermissionRequestDto(id, asked.sorted()),
            setupUntil = setupUntil(connection),
            pausedUntil = pausedUntil(connection),
            askFirst = connection.askFirst,
            lastActive = connection.lastActive,
        )
    }
}
