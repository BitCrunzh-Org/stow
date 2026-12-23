package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.RejectReason
import app.stow.api.TaskDto
import app.stow.server.store.AccountStore
import app.stow.server.store.AppliedActionStore
import app.stow.server.store.ReminderSettingsRows
import app.stow.server.store.TaskStore
import app.stow.server.store.ViewSettingsRows
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import kotlin.time.Instant

/**
 * Applies the actions of one account (AC-14 … AC-18; ADR-0007).
 *
 * Actions are applied one after another in the order sent, each in its own
 * transaction together with its stored result, so a rejected action changes
 * nothing and the ones after it are still applied. Each transaction first
 * locks the account row, so two requests of one account never apply actions
 * at the same time: an action id seen in the stored results is answered with
 * that result and not applied again, also when the same id arrives in two
 * requests at once.
 *
 * After a batch in which at least one action that touches the plan (any but
 * `UpdateViewSettings`, `UpdateReminderSettings`, `AnswerCheckIn` and `MarkSubtask`) was newly applied, the planner
 * runs for the account at the server clock's "now" in the user's time zone,
 * in one more transaction (AC-17), and then [onReplanned] is called with the
 * account id, so its scheduled re-plan follows the new plan (AC-22).
 */
class ActionService(
    private val database: Database,
    private val accounts: AccountStore,
    private val tasks: TaskStore,
    private val applied: AppliedActionStore,
    private val clock: Clock,
    private val onReplanned: (accountId: Long) -> Unit = {},
) {
    private val runs = PlanRuns(tasks)
    private val planActions = PlanActions(tasks, runs)
    private val checkInActions = CheckInActions(tasks)
    private val subtaskActions = SubtaskActions()

    /** One result per action of [accountId], in order; null when the account no longer exists. */
    fun apply(
        accountId: Long,
        actions: List<Action>,
    ): List<ActionResult>? {
        val results = ArrayList<ActionResult>(actions.size)
        var changed = false
        for (action in actions) {
            val (result, fresh) = applyOne(accountId, action) ?: return null
            results += result
            changed = changed || (fresh && result is ActionResult.Applied && action.touchesPlan())
        }
        if (changed) {
            replan(accountId)
            onReplanned(accountId)
        }
        return results
    }

    /** The result of [action] and whether it was applied now (not a stored result); null without the account. */
    private fun applyOne(
        accountId: Long,
        action: Action,
    ): Pair<ActionResult, Boolean>? =
        transaction(database) {
            if (!accounts.lockInTransaction(accountId)) return@transaction null
            applied.findInTransaction(accountId, action.clientActionId)?.let { return@transaction it to false }
            if (action is Action.MarkSubtask) {
                // Subtasks are not stored yet (spec 006 T-2): refused and not recorded, so a resend is applied later.
                return@transaction ActionResult.Rejected(action.clientActionId, RejectReason.NOT_APPLICABLE) to true
            }
            val result =
                taskAction(accountId, action)
                    ?: viewSettingsAction(accountId, action)
                    ?: subtaskActions.applyInTransaction(accountId, ActorDto.USER, action, now())
                    ?: checkInActions.applyInTransaction(accountId, action, now())
                    ?: checkNotNull(planActions.applyInTransaction(accountId, action, now()))
            applied.recordInTransaction(accountId, result, now())
            result to true
        }

    private fun replan(accountId: Long) {
        transaction(database) {
            if (accounts.lockInTransaction(accountId)) runs.replan(accountId, now())
        }
    }

    /** The result of a task action (add, edit, delete), or null for any other action. */
    private fun taskAction(
        accountId: Long,
        action: Action,
    ): ActionResult? =
        when (action) {
            is Action.AddTask -> addTask(accountId, action)
            is Action.EditTask -> found(action, editTask(accountId, action.task))
            is Action.DeleteTask -> found(action, tasks.deleteInTransaction(accountId, action.taskId, now()))
            else -> null
        }

    /**
     * Stores the view settings of `UpdateViewSettings` (spec 003 AC-49) or
     * the reminder settings of `UpdateReminderSettings` (spec 004 AC-3), or
     * null for any other action. They do not touch the plan, so they need no
     * plan settings and never reject.
     */
    private fun viewSettingsAction(
        accountId: Long,
        action: Action,
    ): ActionResult? =
        when (action) {
            is Action.UpdateViewSettings -> ViewSettingsRows.put(accountId, action.settings, now())
            is Action.UpdateReminderSettings -> ReminderSettingsRows.put(accountId, action.settings, now())
            else -> null
        }?.let { ActionResult.Applied(action.clientActionId) }

    /** Whether applying this action can change the plan, so the planner must run after it. */
    private fun Action.touchesPlan(): Boolean =
        when (this) {
            is Action.UpdateViewSettings,
            is Action.UpdateReminderSettings,
            is Action.AnswerCheckIn,
            is Action.MarkSubtask,
            -> false

            else -> true
        }

    /** Replaces the task; its occurrences nothing has touched yet follow the edit. */
    private fun editTask(
        accountId: Long,
        task: TaskDto,
    ): Boolean {
        val found = tasks.replaceInTransaction(accountId, task, now())
        if (found) runs.refreshAfterEdit(accountId, task.id, now())
        return found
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
        // Its occurrences are stored at once, so later actions in the batch can name them.
        runs.fillWindow(accountId, now())
        return ActionResult.Applied(action.clientActionId)
    }

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }
}
