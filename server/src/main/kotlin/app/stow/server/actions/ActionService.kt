package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.RejectReason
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
 * `UpdateViewSettings`, `UpdateReminderSettings`, `MarkSubtask` and an `AnswerCheckIn` that does nothing more) was
 * newly applied, the planner runs for the account at the server clock's "now" in the user's time zone,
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
    private val taskActions = TaskActions(tasks, runs)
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
            val (result, touched) = applyOne(by, action) ?: return null
            results += result
            changed = changed || touched
        }
        if (changed) afterChange(by.userId)
        return results
    }

    /**
     * Applies an action of [by] that waited for the user (spec 005 AC-13), as
     * if [by] sent it now. [take] gives it in the same transaction, with the
     * accounts locked, instead of [Acting.checkInTransaction]. Null when an
     * account no longer exists or [take] finds no action. No result is stored.
     */
    internal fun applyApproved(
        by: Acting,
        take: () -> Checked?,
    ): ActionResult? {
        val result =
            by.inTransaction(database) {
                val taken = if (by.lockInTransaction()) take() else null
                taken?.let { settle(by, clientActionId = "", it) }
            }
        if (result is ActionResult.Applied) afterChange(by.userId)
        return result
    }

    private fun afterChange(accountId: Long) {
        replan(accountId)
        onReplanned(accountId)
    }

    /** The result of [action] and whether it changed the plan now (not a stored result); null without the account. */
    private fun applyOne(
        by: Acting,
        action: Action,
    ): Pair<ActionResult, Boolean>? =
        by.inTransaction(database) {
            if (!by.lockInTransaction()) return@inTransaction null
            applied.findInTransaction(by.resultsId, action.clientActionId)?.let { return@inTransaction it to false }
            val checked = by.checkInTransaction(action, now())
            val result = settle(by, action.clientActionId, checked)
            applied.recordInTransaction(by.resultsId, result, now())
            result to (result is ActionResult.Applied && checked.touchesPlan())
        }

    /** Does what [checked] says of the action [clientActionId] of [by], inside the caller's transaction. */
    private fun settle(
        by: Acting,
        clientActionId: String,
        checked: Checked,
    ): ActionResult =
        when (checked) {
            is Checked.Allowed -> {
                by
                    .applyInTransaction(checked.action, now()) { applyAllowed(by, checked.action, checked.then) }
                    .also { if (it is ActionResult.Applied) watch.changed(by.userId, now()) }
            }

            is Checked.Refused -> {
                ActionResult.Rejected(clientActionId, checked.reason)
            }

            is Checked.AskFirst -> {
                checked.store()
                ActionResult.Proposed(clientActionId)
            }
        }

    /** Applies [action] and [then] what goes with it. If only the first can be applied, both are rolled back. */
    private fun applyAllowed(
        by: Acting,
        action: Action,
        then: Action? = null,
    ): ActionResult {
        val result =
            taskActions.applyInTransaction(by, action, now())
                ?: viewSettingsAction(by.userId, action)
                ?: subtaskActions.applyInTransaction(by.userId, by.actor, action, now())
                ?: checkInActions.applyInTransaction(by.userId, action, now())
                ?: checkNotNull(planActions.applyInTransaction(by, action, now()))
        if (then != null && result is ActionResult.Applied) {
            check(applyAllowed(by, then) is ActionResult.Applied) { "The rest of an action was refused" }
        }
        return result
    }

    private fun replan(accountId: Long) {
        transaction(database) {
            if (accounts.lockInTransaction(accountId)) runs.replan(accountId, now())
        }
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

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }
}

/** Whether what was allowed can change the plan. */
private fun Checked.touchesPlan(): Boolean =
    when (this) {
        is Checked.Allowed -> action.touchesPlan() || then?.touchesPlan() == true
        is Checked.Refused, is Checked.AskFirst -> false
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
