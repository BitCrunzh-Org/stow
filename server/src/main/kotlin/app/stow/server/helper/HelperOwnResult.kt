package app.stow.server.helper

import app.stow.domain.helper.Permission
import app.stow.server.db.HelperConnectionsTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Clock

/** What came of a helper changing something of their own: what is Handled, or their alert settings. */
enum class HelperOwnResult {
    /** It is stored. */
    DONE,

    /** The helper lacks a permission it needs now, and nothing has changed. */
    NOT_ALLOWED,

    /** The connection has ended. */
    NOT_CONNECTED,
}

/**
 * Runs [change] in one transaction if what the helper of [connection] may do
 * now [isEnough].
 *
 * The connection is read and locked again, after both accounts as everywhere,
 * so a permission taken away, a pause or an ending counts, and the plan does
 * not change meanwhile. [change] gets it as it is then.
 */
internal fun changingOwn(
    database: Database,
    clock: Clock,
    connection: HelperConnection,
    isEnough: (Set<Permission>) -> Boolean,
    change: (HelperConnection) -> Unit,
): HelperOwnResult =
    changing(database) {
        val isThere = lockAccounts(connection.userId, connection.helperId)
        val current = if (isThere) lockSettled(HelperConnectionsTable.id eq connection.id) else null
        when {
            current == null -> HelperOwnResult.NOT_CONNECTED
            !isEnough(current.access.effective(clock.now())) -> HelperOwnResult.NOT_ALLOWED
            else -> HelperOwnResult.DONE.also { change(current) }
        }
    }
