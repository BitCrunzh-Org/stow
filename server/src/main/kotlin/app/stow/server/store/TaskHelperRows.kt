package app.stow.server.store

import app.stow.api.TaskDto
import app.stow.server.db.Tasks
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.jdbc.select

/** Which tasks a helper has added (spec 005 AC-30, AC-41), inside the caller's transaction. */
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

    /**
     * Those of [tasks] of [accountId] that a helper added with that helper's nickname of then (AC-41), and the
     * others as they are. For the user only.
     */
    fun withNames(
        accountId: Long,
        tasks: List<TaskDto>,
    ): List<TaskDto> {
        if (tasks.isEmpty()) return tasks
        val names =
            Tasks
                .select(Tasks.id, Tasks.addedByName)
                .where { (Tasks.accountId eq accountId) and Tasks.addedByName.isNotNull() }
                .associate { it[Tasks.id] to it[Tasks.addedByName] }
        return tasks.map { it.copy(addedBy = names[it.id]) }
    }
}
