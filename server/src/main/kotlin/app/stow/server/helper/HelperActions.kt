package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.EntityKind
import app.stow.api.RejectReason
import app.stow.api.TaskDto
import app.stow.domain.helper.HelperRules
import app.stow.server.actions.Acting
import app.stow.server.actions.ActionService
import app.stow.server.actions.Checked
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.store.ChangeLogRows
import app.stow.server.store.TaskStore
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import kotlin.time.Instant

/** Applies a helper's actions to the plan of the user they are connected to (spec 005 AC-29 to AC-32). */
class HelperActions(
    private val service: ActionService,
    private val tasks: TaskStore,
) {
    /** One result per action, in order; null when one of the two accounts no longer exists. */
    fun apply(
        connection: HelperConnection,
        actions: List<Action>,
    ): List<ActionResult>? = service.apply(ActingHelper(connection, tasks), actions)
}

/**
 * The helper of [connection]. Before each action the connection is read and
 * locked again, so a permission taken away, a pause or an ending counts from
 * the next action on, and none of them can come between the check and the change.
 *
 * Locks are taken in the order every change to a connection uses: both
 * accounts (by id), then the connection. The helper's account must be among
 * them, as storing a result or a task with the helper's id locks its row too.
 */
private class ActingHelper(
    private val connection: HelperConnection,
    private val tasks: TaskStore,
) : Acting {
    override val userId = connection.userId
    override val resultsId = connection.helperId
    override val actor = ActorDto.HELPER
    override val helperId = connection.helperId

    override fun <T> inTransaction(
        database: Database,
        block: () -> T,
    ): T = changing(database, block)

    override fun lockInTransaction(): Boolean = lockAccounts(userId, helperId)

    /**
     * Permission comes first, so without it every task gives the same answer.
     * With it, a private task gives the same as one that does not exist.
     */
    override fun checkInTransaction(
        action: Action,
        at: Instant,
    ): Checked {
        val access = lock(HelperConnectionsTable.id eq connection.id)?.access
        val request = helperRequestOf(action, userId, helperId, tasks)
        val allowed =
            access != null && request != null &&
                request.rules.all { rule -> request.facts.all { HelperRules.allows(rule, access, it, at) } }
        return when {
            !allowed -> Checked.Refused(RejectReason.NOT_ALLOWED)
            request.tasks.any { it == null } -> Checked.Refused(RejectReason.TASK_NOT_FOUND)
            action is Action.AddTask && wasUsed(action.task.id) -> Checked.Refused(RejectReason.NOT_APPLICABLE)
            action is Action.EditTask -> Checked.Allowed(withUnseenOf(request.tasks.single(), action))
            else -> Checked.Allowed(action)
        }
    }

    /** Lists what the action did for the user, together with it or not at all (AC-40). */
    override fun applyInTransaction(
        action: Action,
        at: Instant,
        apply: () -> ActionResult,
    ): ActionResult {
        val outcome = HelperActivityWatch(userId, tasks).before(action)
        val result = apply()
        if (result is ActionResult.Applied) insertActivity(userId, helperId, outcome(), at)
        return result
    }

    /** Whether the user has or had a task [taskId]: shared, private and deleted ones give the helper one answer. */
    private fun wasUsed(taskId: String): Boolean = ChangeLogRows.has(userId, EntityKind.TASK, taskId)

    /** [edit] with what the helper cannot see as [stored]: the subtasks, until T-29. */
    private fun withUnseenOf(
        stored: TaskDto?,
        edit: Action.EditTask,
    ): Action.EditTask = edit.copy(task = edit.task.copy(subtasks = stored?.subtasks.orEmpty()))
}
