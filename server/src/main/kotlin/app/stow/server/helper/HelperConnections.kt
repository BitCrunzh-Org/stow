package app.stow.server.helper

import app.stow.api.helper.PermissionsChanged
import app.stow.domain.helper.AlertSettings
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.actions.PlanWatch
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.HelperInvitationsTable
import kotlinx.datetime.LocalDate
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
    /** The id of the open request, whose permissions are [asked]. */
    val requestId: Long? = null,
    /** What the user offered, only while [waiting]; it gives no access. */
    val offered: Set<Permission>? = null,
    /** What the user has changed since the helper was last shown their permissions; null for nothing. */
    val changed: PermissionsChanged? = null,
    /** The day the user chose for the pause to end, also when it has ended; [access] has the moment. */
    val pausedUntilDay: LocalDate? = null,
    /** The user approves each task the helper adds (AC-13). */
    val askFirst: Boolean = false,
    /** The day the helper last used the plan, where the user is (AC-12); null before the first time. */
    val lastActive: LocalDate? = null,
)

/**
 * Connections between users and helpers (spec 005 AC-8, AC-9, AC-16). A user
 * has at most one helper and a helper at most one user; a waiting connection
 * counts for both. [watch] is told of a new connection.
 */
class HelperConnections(
    private val database: Database,
    private val clock: Clock,
    private val watch: PlanWatch = PlanWatch.None,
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

    /**
     * Ends the connection at once, with its open request, pause and setup
     * rights, and drops any invitation between the two; tasks stay. Whoever of
     * the two is not [endedBy] gets an end note. Nothing happens when it has
     * already ended, so of two calls at once only one leaves a note.
     */
    fun end(
        connectionId: Long,
        endedBy: Long? = null,
    ) {
        changing(database) {
            val connection = findConnection(HelperConnectionsTable.id eq connectionId)
            if (connection != null && lockAccounts(connection.userId, connection.helperId)) {
                val ended = HelperConnectionsTable.deleteWhere { id eq connectionId } > 0
                if (ended) settleEnd(connection.userId, connection.helperId, endedBy)
            }
        }
    }

    private fun settleEnd(
        userId: Long,
        helperId: Long,
        endedBy: Long?,
    ) {
        dropInvitation(userId, helperId)
        dropInvitation(helperId, userId)
        if (userId != endedBy) insertEndNote(userId, ConnectionSide.USER, otherId = helperId)
        if (helperId != endedBy) insertEndNote(helperId, ConnectionSide.HELPER, otherId = userId)
    }

    /** Drops the invitation from [from] that [to] has typed the right code for, if any. */
    private fun dropInvitation(
        from: Long,
        to: Long,
    ) {
        HelperInvitationsTable.deleteWhere { (accountId eq from) and (helperId eq to) }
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
                it[shownPermissions] = offer[HelperInvitationsTable.permissions]
                it[waiting] = asked != null
                it[createdAt] = now
                it[alertsLookedAt] = now
                it.set(AlertSettings())
                it[askFirst] = false
            } get HelperConnectionsTable.id
        if (asked != null) {
            insertRequest(connectionId, asked, now)
        }
        HelperInvitationsTable.deleteWhere { id eq offer[HelperInvitationsTable.id] }
        watch.changed(offer[HelperInvitationsTable.accountId], now)
        return checkNotNull(findConnection(HelperConnectionsTable.id eq connectionId))
    }

    private fun read(which: Op<Boolean>): HelperConnection? = transaction(database) { findConnection(which) }
}
