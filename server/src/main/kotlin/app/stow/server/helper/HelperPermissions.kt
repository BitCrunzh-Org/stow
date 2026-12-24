package app.stow.server.helper

import app.stow.domain.helper.Permission
import app.stow.server.actions.PlanWatch
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.HelperRequestsTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock

/**
 * Changes what the helper of a connection may do, and what they ask for (spec
 * 005 AC-8, AC-11). Only [change] and [settle], both by the user, give or take
 * permissions. Each call first locks the connection's row, so two requests at
 * once run one after the other and the later one sees what the first did.
 *
 * Before [change] and [settle] give or take permissions, [watch] is told, so
 * that alerts follow the permissions of each moment (AC-35). For that they lock
 * the user's account before the connection.
 */
class HelperPermissions(
    private val database: Database,
    private val clock: Clock,
    private val watch: PlanWatch = PlanWatch.None,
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
            val connection =
                if (lockAccounts(userId)) lockSettled(HelperConnectionsTable.accountId eq userId) else null
            if (connection != null) {
                watch.changed(userId, clock.now())
                store(connection, permissions)
            }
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
            val current = if (lockAccounts(userId)) lock(HelperConnectionsTable.accountId eq userId) else null
            val connection = current?.takeIf { it.requestId == requestId }
            if (connection != null) {
                watch.changed(userId, clock.now())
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
