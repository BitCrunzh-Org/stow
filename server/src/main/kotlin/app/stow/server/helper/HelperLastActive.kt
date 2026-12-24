package app.stow.server.helper

import app.stow.server.db.HelperConnectionsTable
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock

/**
 * Keeps which day a helper last used the user's plan (spec 005 AC-12): the day
 * where the user is, and no more than that.
 */
class HelperLastActive(
    private val database: Database,
    private val clock: Clock,
) {
    /**
     * The helper of [connection], as just read, uses the plan now. The page asks every minute, so this writes, and
     * locks the connection's row, only when the stored day is another one. It locks nothing else.
     */
    fun seen(connection: HelperConnection) {
        changing(database) {
            val today = clock.now().toLocalDateTime(storedZone(connection.userId)).date
            if (connection.lastActive != today) {
                val stored = HelperConnectionsTable.lastActive
                // Of requests at the same time only the first one writes.
                HelperConnectionsTable.update({
                    (HelperConnectionsTable.id eq connection.id) and (stored.isNull() or (stored neq today))
                }) { it[lastActive] = today }
            }
        }
    }
}
