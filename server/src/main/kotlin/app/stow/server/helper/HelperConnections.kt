package app.stow.server.helper

import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.HelperInvitationsTable
import app.stow.server.db.HelperRequestsTable
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import kotlin.time.Instant

/** What [HelperConnections.connect] did. */
sealed interface ConnectResult {
    /** The two are connected, or waiting for the user to settle what the helper asked for. */
    data class Connected(
        val connection: HelperConnection,
    ) : ConnectResult

    /** This helper has no such offer (any more). */
    data object NotValid : ConnectResult

    data class Refused(
        val reason: ConnectRefusal,
    ) : ConnectResult
}

/** The connection between a user and their helper, as it is right now. */
data class HelperConnection(
    val id: Long,
    val userId: Long,
    val helperId: Long,
    /** The user has not settled what the helper asked for. */
    val waiting: Boolean,
    /** The permissions the helper has asked for and the user has not answered, if any. */
    val asked: Set<Permission>?,
    /** What the helper may do; nothing while [waiting]. */
    val access: HelperAccess,
)

/**
 * Connections between users and helpers (spec 005 AC-8, AC-9, AC-16). A user
 * has at most one helper and a helper at most one user; a waiting connection
 * counts for both.
 */
class HelperConnections(
    private val database: Database,
    private val clock: Clock,
) {
    /**
     * [helperId] answers the offer they got from [HelperInvitations.redeem]
     * while the invitation still lasts, which uses it up. With [asked] null
     * they accept the offer as it is; otherwise the connection waits for the
     * user and gives no access until then (AC-8).
     */
    fun connect(
        invitationId: Long,
        helperId: Long,
        asked: Set<Permission>? = null,
    ): ConnectResult {
        val now = clock.now()
        return changing(database) {
            val offer = lockOffer(invitationId, helperId, now)
            val refusal = offer?.let { refusal(it[HelperInvitationsTable.accountId], helperId) }
            when {
                offer == null -> ConnectResult.NotValid
                refusal != null -> ConnectResult.Refused(refusal)
                else -> ConnectResult.Connected(store(offer, helperId, asked, now))
            }
        }
    }

    /** The connection of [userId] with their helper, or null. */
    fun ofUser(userId: Long): HelperConnection? = read(HelperConnectionsTable.accountId eq userId)

    /** The connection of [helperId] with the user they help, or null. */
    fun ofHelper(helperId: Long): HelperConnection? = read(HelperConnectionsTable.helperId eq helperId)

    /** Ends the connection at once, with any open request; nothing happens when it has already ended. */
    fun end(connectionId: Long) {
        changing(database) { HelperConnectionsTable.deleteWhere { id eq connectionId } }
    }

    /** The invitation [helperId] typed the right code for, with both accounts and its own row locked. */
    private fun lockOffer(
        invitationId: Long,
        helperId: Long,
        now: Instant,
    ): ResultRow? {
        val offered =
            (HelperInvitationsTable.id eq invitationId) and
                (HelperInvitationsTable.helperId eq helperId) and
                (HelperInvitationsTable.expiresAt greater now)
        val userId =
            HelperInvitationsTable
                .select(HelperInvitationsTable.accountId)
                .where { offered }
                .singleOrNull()
                ?.get(HelperInvitationsTable.accountId)
        return if (userId != null && lockAccounts(userId, helperId)) {
            HelperInvitationsTable
                .selectAll()
                .where { offered }
                .forUpdate(ForUpdateOption.ForUpdate)
                .singleOrNull()
        } else {
            null
        }
    }

    private fun store(
        offer: ResultRow,
        helperId: Long,
        asked: Set<Permission>?,
        now: Instant,
    ): HelperConnection {
        val connectionId =
            HelperConnectionsTable.insert {
                it[accountId] = offer[HelperInvitationsTable.accountId]
                it[HelperConnectionsTable.helperId] = helperId
                it[permissions] = offer[HelperInvitationsTable.permissions]
                it[waiting] = asked != null
                it[createdAt] = now
            } get HelperConnectionsTable.id
        if (asked != null) {
            HelperRequestsTable.insert {
                it[HelperRequestsTable.connectionId] = connectionId
                it[permissions] = asked.toStored()
                it[createdAt] = now
            }
        }
        HelperInvitationsTable.deleteWhere { id eq offer[HelperInvitationsTable.id] }
        return checkNotNull(find(HelperConnectionsTable.id eq connectionId))
    }

    private fun read(which: Op<Boolean>): HelperConnection? = transaction(database) { find(which) }

    private fun find(which: Op<Boolean>): HelperConnection? =
        HelperConnectionsTable
            .join(HelperRequestsTable, JoinType.LEFT, HelperConnectionsTable.id, HelperRequestsTable.connectionId)
            .selectAll()
            .where { which }
            .singleOrNull()
            ?.toConnection()

    private fun ResultRow.toConnection(): HelperConnection {
        val waiting = this[HelperConnectionsTable.waiting]
        val permissions =
            if (waiting) emptySet() else storedPermissions(this[HelperConnectionsTable.permissions])
        return HelperConnection(
            id = this[HelperConnectionsTable.id],
            userId = this[HelperConnectionsTable.accountId],
            helperId = this[HelperConnectionsTable.helperId],
            waiting = waiting,
            asked = getOrNull(HelperRequestsTable.permissions)?.let(::storedPermissions),
            // Setup rights and pauses come with their routes (T-7).
            access = HelperAccess(permissions, setupRightsUntil = null, pausedUntil = null),
        )
    }
}
