package app.stow.server.helper

import app.stow.domain.helper.Permission
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.HelperRequestsTable
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock

/**
 * Changes what the helper of a connection may do, and what they ask for (spec
 * 005 AC-8, AC-11). Only [change] and [settle], both by the user, give or take
 * permissions. Each call first locks the connection's row, so two requests at
 * once run one after the other and the later one sees what the first did.
 */
class HelperPermissions(
    private val database: Database,
    private val clock: Clock,
) {
    /**
     * [userId] sets the permissions of their helper to [permissions]. False,
     * and nothing changes, without a connection or while it waits: only
     * [settle] opens a waiting one.
     */
    fun change(
        userId: Long,
        permissions: Set<Permission>,
    ): Boolean =
        changing(database) {
            val connection = lockSettled(HelperConnectionsTable.accountId eq userId)
            if (connection != null) store(connection, permissions)
            connection != null
        }

    /**
     * [userId] answers the open request [requestId] of their helper: approves
     * with the [permissions] the helper then has, or declines with null. False,
     * and nothing changes, when it is not their open request (any more).
     *
     * This settles a waiting connection either way; declined, it gets what the
     * user first offered. The helper is not told of that as a change. On a
     * connection that was settled before, declining changes no permission and
     * approving is a change like any other.
     */
    fun settle(
        userId: Long,
        requestId: Long,
        permissions: Set<Permission>?,
    ): Boolean =
        changing(database) {
            val connection =
                lock(HelperConnectionsTable.accountId eq userId)?.takeIf { it.requestId == requestId }
            if (connection != null) {
                (permissions ?: connection.offered)?.let { store(connection, it) }
                HelperRequestsTable.deleteWhere { id eq requestId }
            }
            connection != null
        }

    /**
     * The helper of the settled connection [connectionId] asks for
     * [permissions]. This replaces an open request under a new id, so the user
     * cannot approve one they have not seen. False when the connection has ended.
     */
    fun ask(
        connectionId: Long,
        permissions: Set<Permission>,
    ): Boolean =
        changing(database) {
            val connection = lockSettled(HelperConnectionsTable.id eq connectionId)
            if (connection != null) {
                HelperRequestsTable.deleteWhere { HelperRequestsTable.connectionId eq connectionId }
                insertRequest(connectionId, permissions, clock.now())
            }
            connection != null
        }

    /** The helper of [connectionId] has been shown that they have [permissions]. This gives them nothing. */
    fun shown(
        connectionId: Long,
        permissions: Set<Permission>,
    ) {
        changing(database) {
            HelperConnectionsTable.update({ HelperConnectionsTable.id eq connectionId }) {
                it[shownPermissions] = permissions.toStored()
            }
        }
    }

    private fun lockSettled(which: Op<Boolean>): HelperConnection? = lock(which)?.takeIf { !it.waiting }

    /**
     * The connection that fits [which], as it is once its row is locked. The
     * row is locked by its primary key, the same way as every change to it, so
     * two changes cannot lock each other out.
     */
    private fun lock(which: Op<Boolean>): HelperConnection? {
        val connectionId =
            HelperConnectionsTable
                .select(HelperConnectionsTable.id)
                .where { which }
                .singleOrNull()
                ?.get(HelperConnectionsTable.id) ?: return null
        val byId = HelperConnectionsTable.id eq connectionId
        return HelperConnectionsTable
            .select(HelperConnectionsTable.id)
            .where { byId }
            .forUpdate(ForUpdateOption.ForUpdate)
            .singleOrNull()
            ?.let { findConnection(byId) }
    }

    private fun store(
        connection: HelperConnection,
        permissions: Set<Permission>,
    ) {
        HelperConnectionsTable.update({ HelperConnectionsTable.id eq connection.id }) {
            it[HelperConnectionsTable.permissions] = permissions.toStored()
            if (connection.waiting) {
                it[waiting] = false
                it[shownPermissions] = permissions.toStored()
            }
        }
    }
}
