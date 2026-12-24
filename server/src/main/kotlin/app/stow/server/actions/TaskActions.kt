package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.RejectReason
import app.stow.api.TaskDto
import app.stow.server.store.TaskStore
import kotlin.time.Instant

/** Adds, edits and deletes tasks (AC-15), inside the caller's transaction. */
internal class TaskActions(
    private val tasks: TaskStore,
    private val runs: PlanRuns,
) {
    /** The result of a task action (add, edit, delete), or null for any other action. */
    fun applyInTransaction(
        by: Acting,
        action: Action,
        at: Instant,
    ): ActionResult? =
        when (action) {
            is Action.AddTask -> addTask(by, action, at)
            is Action.EditTask -> found(action, editTask(by, action.task, at))
            is Action.DeleteTask -> found(action, tasks.deleteInTransaction(by.userId, action.taskId, at))
            else -> null
        }

    /** Replaces the task; its occurrences nothing has touched yet follow the edit. */
    private fun editTask(
        by: Acting,
        task: TaskDto,
        at: Instant,
    ): Boolean {
        val found = tasks.replaceInTransaction(by.userId, task, at, by.actor)
        if (found) runs.refreshAfterEdit(by.userId, task.id, at)
        return found
    }

    /** Adds the task under the id the client chose, unless the account already has a task with that id. */
    private fun addTask(
        by: Acting,
        action: Action.AddTask,
        at: Instant,
    ): ActionResult {
        if (tasks.existsInTransaction(by.userId, action.task.id)) {
            return ActionResult.Rejected(action.clientActionId, RejectReason.NOT_APPLICABLE)
        }
        tasks.addInTransaction(by.userId, action.task, at, by.actor, addedByHelper = by.helperId)
        // Its occurrences are stored at once, so later actions in the batch can name them.
        runs.fillWindow(by.userId, at)
        return ActionResult.Applied(action.clientActionId)
    }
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
