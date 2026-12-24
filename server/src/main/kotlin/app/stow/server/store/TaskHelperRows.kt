package app.stow.server.store

import app.stow.server.db.Tasks
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.select

/** Which tasks a helper has added (spec 005 AC-30), inside the caller's transaction. */
internal object TaskHelperRows {
    /** The ids of the tasks of [accountId] that the helper with the account [helperId] added. */
    fun addedBy(
        accountId: Long,
        helperId: Long,
    ): Set<String> =
        Tasks
            .select(Tasks.id)
            .where { (Tasks.accountId eq accountId) and (Tasks.addedByHelper eq helperId) }
            .map { it[Tasks.id] }
            .toSet()
}
