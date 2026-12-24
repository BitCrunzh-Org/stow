package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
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
 * Applies the actions on one user's plan (AC-14 … AC-18; ADR-0007), sent by
 * the user or by their helper ([Acting]; spec 005 AC-29).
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
 *
 * [watch] is told of every newly applied action and of the re-plan, each in the
 * same transaction.
 */
class ActionService(
    private val database: Database,
    private val accounts: AccountStore,
    private val tasks: TaskStore,
    private val clock: Clock,
    private val watch: PlanWatch = PlanWatch.None,
    private val onReplanned: (accountId: Long) -> Unit = {},
) {
    private val applied = AppliedActionStore()
    private val runs = PlanRuns(tasks, watch)
    private val planActions = PlanActions(tasks, runs)
    private val checkInActions = CheckInActions(tasks, watch)
    private val subtaskActions = SubtaskActions()

    /** One result per action of [accountId], in order; null when the account no longer exists. */
    fun apply(
        accountId: Long,
        actions: List<Action>,
    ): List<ActionResult>? = apply(ActingUser(accountId, accounts), actions)

    /** One result per action of [by], in order; null when an account no longer exists. */
    internal fun apply(
        by: Acting,
        actions: List<Action>,
    ): List<ActionResult>? {
        val results = ArrayList<ActionResult>(actions.size)
        var changed = false
        for (action in actions) {
            val (result, fresh) = applyOne(by, action) ?: return null
            results += result
            changed = changed || (fresh && result is ActionResult.Applied && action.touchesPlan())
        }
        if (changed) {
            replan(by.userId)
            onReplanned(by.userId)
        }
        return results
    }

    /** The result of [action] and whether it was applied now (not a stored result); null without the account. */
    private fun applyOne(
        by: Acting,
        action: Action,
    ): Pair<ActionResult, Boolean>? =
        by.inTransaction(database) {
            if (!by.lockInTransaction()) return@inTransaction null
            applied.findInTransaction(by.resultsId, action.clientActionId)?.let { return@inTransaction it to false }
            val result =
                when (val checked = by.checkInTransaction(action, now())) {
                    is Checked.Allowed -> {
                        by
                            .applyInTransaction(checked.action, now()) { applyAllowed(by, checked.action) }
                            .also { if (it is ActionResult.Applied) watch.changed(by.userId, now()) }
                    }

                    is Checked.Refused -> {
                        ActionResult.Rejected(action.clientActionId, checked.reason)
                    }
                }
            applied.recordInTransaction(by.resultsId, result, now())
            result to true
        }

    private fun applyAllowed(
        by: Acting,
        action: Action,
    ): ActionResult =
        taskAction(by, action)
            ?: viewSettingsAction(by.userId, action)
            ?: subtaskActions.applyInTransaction(by.userId, by.actor, action, now())
            ?: checkInActions.applyInTransaction(by.userId, action, now())
            ?: checkNotNull(planActions.applyInTransaction(by, action, now()))

    private fun replan(accountId: Long) {
        transaction(database) {
            if (accounts.lockInTransaction(accountId)) runs.replan(accountId, now())
        }
    }

    /** The result of a task action (add, edit, delete), or null for any other action. */
    private fun taskAction(
        by: Acting,
        action: Action,
    ): ActionResult? =
        when (action) {
            is Action.AddTask -> addTask(by, action)
            is Action.EditTask -> found(action, editTask(by, action.task))
            is Action.DeleteTask -> found(action, tasks.deleteInTransaction(by.userId, action.taskId, now()))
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

    /** Replaces the task; its occurrences nothing has touched yet follow the edit. */
    private fun editTask(
        by: Acting,
        task: TaskDto,
    ): Boolean {
        val found = tasks.replaceInTransaction(by.userId, task, now(), by.actor)
        if (found) runs.refreshAfterEdit(by.userId, task.id, now())
        return found
    }

    /** Adds the task under the id the client chose, unless the account already has a task with that id. */
    private fun addTask(
        by: Acting,
        action: Action.AddTask,
    ): ActionResult {
        if (tasks.existsInTransaction(by.userId, action.task.id)) {
            return ActionResult.Rejected(action.clientActionId, RejectReason.NOT_APPLICABLE)
        }
        tasks.addInTransaction(by.userId, action.task, now(), by.actor, addedByHelper = by.helperId)
        // Its occurrences are stored at once, so later actions in the batch can name them.
        runs.fillWindow(by.userId, now())
        return ActionResult.Applied(action.clientActionId)
    }

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }
}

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

private fun found(
    action: Action,
    found: Boolean,
): ActionResult =
    if (found) {
        ActionResult.Applied(action.clientActionId)
    } else {
        ActionResult.Rejected(action.clientActionId, RejectReason.TASK_NOT_FOUND)
    }
