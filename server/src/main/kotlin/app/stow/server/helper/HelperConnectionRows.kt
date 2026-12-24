package app.stow.server.helper

import app.stow.api.helper.PermissionsChanged
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.HelperRequestsTable
import kotlinx.datetime.atStartOfDayIn
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/*
 * Reading and locking a connection and storing a request, inside the caller's
 * transaction; shared by HelperConnections, HelperPermissions and
 * HelperAccessTimes.
 */

/** The one connection that fits [which], with its open request, or null. */
internal fun findConnection(which: Op<Boolean>): HelperConnection? =
    HelperConnectionsTable
        .join(HelperRequestsTable, JoinType.LEFT, HelperConnectionsTable.id, HelperRequestsTable.connectionId)
        .selectAll()
        .where { which }
        .singleOrNull()
        ?.toConnection()

/** [lock], or null when the connection waits for the user. */
internal fun lockSettled(which: Op<Boolean>): HelperConnection? = lock(which)?.takeIf { !it.waiting }

/**
 * The connection that fits [which], as it is once its row is locked. The
 * row is locked by its primary key, the same way as every change to it, so
 * two changes cannot lock each other out.
 */
internal fun lock(which: Op<Boolean>): HelperConnection? {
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

private fun ResultRow.toConnection(): HelperConnection {
    val waiting = this[HelperConnectionsTable.waiting]
    val stored = storedPermissions(this[HelperConnectionsTable.permissions])
    val shown = storedPermissions(this[HelperConnectionsTable.shownPermissions])
    val permissions = if (waiting) emptySet() else stored
    val userId = this[HelperConnectionsTable.accountId]
    val pausedUntil = this[HelperConnectionsTable.pausedUntil]
    return HelperConnection(
        id = this[HelperConnectionsTable.id],
        userId = userId,
        helperId = this[HelperConnectionsTable.helperId],
        waiting = waiting,
        asked = getOrNull(HelperRequestsTable.permissions)?.let(::storedPermissions),
        access =
            HelperAccess(
                permissions,
                setupRightsUntil = this[HelperConnectionsTable.setupUntil],
                // From the user's time zone now, so a pause does not end early when they travel (AC-15).
                pausedUntil = pausedUntil?.atStartOfDayIn(storedZone(userId)),
            ),
        requestId = getOrNull(HelperRequestsTable.id),
        offered = stored.takeIf { waiting },
        changed =
            PermissionsChanged(added = (stored - shown).sorted(), removed = (shown - stored).sorted())
                .takeIf { !waiting && stored != shown },
        pausedUntilDay = pausedUntil,
        askFirst = this[HelperConnectionsTable.askFirst],
        lastActive = this[HelperConnectionsTable.lastActive],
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
