package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.RejectReason
import app.stow.server.store.AccountStore
import app.stow.server.store.AppliedActionStore
import app.stow.server.store.TaskStore
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import kotlin.time.Instant

/**
 * Applies the actions of one account (AC-14, AC-15, AC-16; ADR-0007).
 *
 * Actions are applied one after another in the order sent, each in its own
 * transaction together with its stored result, so a rejected action changes
 * nothing and the ones after it are still applied. Each transaction first
 * locks the account row, so two requests of one account never apply actions
 * at the same time: an action id seen in the stored results is answered with
 * that result and not applied again, also when the same id arrives in two
 * requests at once.
 */
class ActionService(
    private val database: Database,
    private val accounts: AccountStore,
    private val tasks: TaskStore,
    private val applied: AppliedActionStore,
    private val clock: Clock,
) {
    /** One result per action of [accountId], in order; null when the account no longer exists. */
    fun apply(
        accountId: Long,
        actions: List<Action>,
    ): List<ActionResult>? {
        val results = ArrayList<ActionResult>(actions.size)
        for (action in actions) {
            results += applyOne(accountId, action) ?: return null
        }
        return results
    }

    private fun applyOne(
        accountId: Long,
        action: Action,
    ): ActionResult? =
        transaction(database) {
            if (!accounts.lockInTransaction(accountId)) return@transaction null
            applied.findInTransaction(accountId, action.clientActionId)?.let { return@transaction it }
            val result = taskAction(accountId, action) ?: return@transaction notYetApplied(action)
            applied.recordInTransaction(accountId, result, now())
            result
        }

    /** The result of a task action (add, edit, delete), or null for any other action. */
    private fun taskAction(
        accountId: Long,
        action: Action,
    ): ActionResult? =
        when (action) {
            is Action.AddTask -> addTask(accountId, action)
            is Action.EditTask -> found(action, tasks.replaceInTransaction(accountId, action.task, now()))
            is Action.DeleteTask -> found(action, tasks.deleteInTransaction(accountId, action.taskId))
            else -> null
        }

    private fun found(
        action: Action,
        found: Boolean,
    ): ActionResult =
        if (found) {
            ActionResult.Applied(action.clientActionId)
        } else {
            ActionResult.Rejected(action.clientActionId, RejectReason.TASK_NOT_FOUND)
        }

    /** Adds the task under the id the client chose, unless the account already has a task with that id. */
    private fun addTask(
        accountId: Long,
        action: Action.AddTask,
    ): ActionResult {
        if (tasks.existsInTransaction(accountId, action.task.id)) {
            return ActionResult.Rejected(action.clientActionId, RejectReason.NOT_APPLICABLE)
        }
        tasks.addInTransaction(accountId, action.task, now())
        return ActionResult.Applied(action.clientActionId)
    }

    /**
     * The occurrence, plan and settings actions come with T-7. Until then they
     * are answered as not applicable and their result is not stored, so a
     * client that sends them again once T-7 is in gets them applied.
     */
    private fun notYetApplied(action: Action): ActionResult {
        val reason = RejectReason.NOT_APPLICABLE
        return ActionResult.Rejected(action.clientActionId, reason)
    }

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }
}
