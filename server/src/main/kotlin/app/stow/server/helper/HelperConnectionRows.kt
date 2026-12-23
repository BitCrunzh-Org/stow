package app.stow.server.helper

import app.stow.api.helper.PermissionsChanged
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.HelperRequestsTable
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/*
 * Reading a connection and storing a request, inside the caller's transaction;
 * shared by HelperConnections and HelperPermissions.
 */

/** The one connection that fits [which], with its open request, or null. */
internal fun findConnection(which: Op<Boolean>): HelperConnection? =
    HelperConnectionsTable
        .join(HelperRequestsTable, JoinType.LEFT, HelperConnectionsTable.id, HelperRequestsTable.connectionId)
        .selectAll()
        .where { which }
        .singleOrNull()
        ?.toConnection()

private fun ResultRow.toConnection(): HelperConnection {
    val waiting = this[HelperConnectionsTable.waiting]
    val stored = storedPermissions(this[HelperConnectionsTable.permissions])
    val shown = storedPermissions(this[HelperConnectionsTable.shownPermissions])
    val permissions = if (waiting) emptySet() else stored
    return HelperConnection(
        id = this[HelperConnectionsTable.id],
        userId = this[HelperConnectionsTable.accountId],
        helperId = this[HelperConnectionsTable.helperId],
        waiting = waiting,
        asked = getOrNull(HelperRequestsTable.permissions)?.let(::storedPermissions),
        // Setup rights and pauses come with their routes (T-7, second half).
        access = HelperAccess(permissions, setupRightsUntil = null, pausedUntil = null),
        requestId = getOrNull(HelperRequestsTable.id),
        offered = stored.takeIf { waiting },
        changed =
            PermissionsChanged(added = (stored - shown).sorted(), removed = (shown - stored).sorted())
                .takeIf { !waiting && stored != shown },
    )
}

/** Stores that the helper of [connectionId], which has no open request, asks for [permissions]. */
internal fun insertRequest(
    connectionId: Long,
    permissions: Set<Permission>,
    now: Instant,
) {
    HelperRequestsTable.insert {
        it[HelperRequestsTable.connectionId] = connectionId
        it[HelperRequestsTable.permissions] = permissions.toStored()
        it[createdAt] = now
    }
}
