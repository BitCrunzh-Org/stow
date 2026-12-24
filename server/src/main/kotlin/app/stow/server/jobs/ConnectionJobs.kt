package app.stow.server.jobs

import app.stow.server.db.HelperConnectionsTable
import app.stow.server.helper.HelperConnection
import app.stow.server.helper.changing
import app.stow.server.helper.findConnection
import app.stow.server.helper.lock
import app.stow.server.helper.lockAccounts
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Instant
import kotlin.time.Instant as KotlinInstant

// What the jobs with one instance for each connection share; the instance id is the connection id.

/**
 * Runs [block] in a transaction with the connection [connectionId] as it is
 * once its user's account and then its own row are locked; null when it has
 * ended.
 */
internal fun <T> withLockedConnection(
    database: Database,
    connectionId: Long,
    block: (HelperConnection?) -> T,
): T =
    changing(database) {
        val byId = HelperConnectionsTable.id eq connectionId
        val userId = findConnection(byId)?.userId
        block(if (userId != null && lockAccounts(userId)) lock(byId) else null)
    }

internal fun KotlinInstant.toJava(): Instant = Instant.ofEpochSecond(epochSeconds, nanosecondsOfSecond.toLong())
