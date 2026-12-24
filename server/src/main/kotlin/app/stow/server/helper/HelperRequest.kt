package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.domain.CheckInKind
import app.stow.domain.coversEveryDay
import app.stow.domain.helper.HelperAction
import app.stow.domain.helper.HelperRules
import app.stow.domain.helper.TaskFacts
import app.stow.server.store.MoveRows
import app.stow.server.store.TaskHelperRows
import app.stow.server.store.TaskStore

/** What an action by a helper asks of [HelperRules]. It is allowed when every one of [rules] allows all [facts]. */
internal class HelperRequest(
    val rules: List<HelperAction>,
    /** The tasks the action names; null for one that is private, or that the user does not have. */
    val tasks: List<TaskDto?>,
    /** The facts of each of [tasks], or of the action alone when it names none. */
    val facts: List<TaskFacts>,
)

/**
 * What [action] by [helperId] on the plan of [userId] asks for, or null when no
 * helper can do it yet. A private task is null here like an unknown one, so
 * nothing about it can show in the answer. Inside the caller's transaction.
 */
internal fun helperRequestOf(
    action: Action,
    userId: Long,
    helperId: Long,
    tasks: TaskStore,
): HelperRequest? {
    val asked = askedBy(action, userId) ?: return null
    val named =
        asked.taskIds.map { id ->
            id?.let { tasks.getInTransaction(userId, it) }?.takeIf { !it.private }
        }
    val added = TaskHelperRows.addedBy(userId, helperId)
    return HelperRequest(
        rules = listOf(asked.rule) + named.filterNotNull().flatMap { moreRulesFor(action, it) },
        tasks = named,
        facts = named.ifEmpty { listOf(null) }.map { factsOf(action, it, added) },
    )
}

/** The rule for an action, and the id of each task it names: null for a move the user does not have. */
private class Asked(
    val rule: HelperAction,
    val taskIds: List<String?>,
) {
    constructor(rule: HelperAction, taskId: String) : this(rule, listOf(taskId))
}

/** What [action] is, or null for settings and push, which wait for T-12. Without `else`, as [HelperRules] is. */
@Suppress("CyclomaticComplexMethod") // one branch per kind of action, by design
private fun askedBy(
    action: Action,
    userId: Long,
): Asked? =
    when (action) {
        is Action.AddTask -> Asked(HelperAction.ADD_TASK, emptyList())

        is Action.EditTask -> Asked(HelperAction.EDIT_TASK, action.task.id)

        is Action.EditOccurrence -> Asked(HelperAction.EDIT_OCCURRENCE, action.taskId)

        is Action.DeleteTask -> Asked(HelperAction.DELETE_TASK, action.taskId)

        is Action.MoveByHand -> Asked(HelperAction.MOVE_BY_HAND, action.taskId)

        is Action.PostponeToAnotherDay -> Asked(HelperAction.POSTPONE_TO_ANOTHER_DAY, action.taskId)

        is Action.ReplanExpired -> Asked(HelperAction.REPLAN_EXPIRED, action.taskId)

        is Action.UndoMoves -> Asked(HelperAction.UNDO_MOVES, taskIdsOf(action, userId))

        is Action.Unanchor -> Asked(HelperAction.UNANCHOR, action.taskId)

        is Action.MarkDone -> Asked(HelperAction.MARK_DONE, action.taskId)

        is Action.MarkSkipped -> Asked(HelperAction.MARK_SKIPPED, action.taskId)

        is Action.MarkSubtask -> Asked(HelperAction.MARK_SUBTASK, action.taskId)

        is Action.PostponeReminder -> Asked(HelperAction.POSTPONE_REMINDER, action.taskId)

        is Action.AnswerCheckIn -> Asked(checkInRule(action.kind), listOfNotNull(action.taskId))

        is Action.UpdatePlanSettings,
        is Action.UpdateViewSettings,
        is Action.UpdateReminderSettings,
        is Action.PushRestOfToday,
        -> null
    }

private fun checkInRule(kind: CheckInKind): HelperAction =
    if (kind == CheckInKind.KEEPS_SLIDING) HelperAction.ANSWER_KEEPS_SLIDING else HelperAction.ANSWER_OTHER_CHECK_IN

private fun taskIdsOf(
    undo: Action.UndoMoves,
    userId: Long,
): List<String?> {
    val ids = undo.moveIds.distinct()
    val moves = MoveRows.byIds(userId, ids).associateBy { it.id }
    return ids.map { moves[it]?.taskId }
}

/** What [action] also does to [task] beside its own rule. */
private fun moreRulesFor(
    action: Action,
    task: TaskDto,
): List<HelperAction> =
    when {
        // Switching Anchored off in the form is unanchoring (AC-32).
        action is Action.EditTask && task.anchored && !action.task.anchored -> {
            listOf(HelperAction.UNANCHOR)
        }

        // Another day for a daily task is stored as skipping this time (spec 003 AC-47).
        action is Action.PostponeToAnotherDay && task.repeat.toDomain().coversEveryDay -> {
            listOf(HelperAction.MARK_SKIPPED)
        }

        else -> {
            emptyList()
        }
    }

private fun factsOf(
    action: Action,
    task: TaskDto?,
    addedByHelper: Set<String>,
): TaskFacts {
    val sent = (action as? Action.AddTask)?.task ?: (action as? Action.EditTask)?.task
    return TaskFacts(
        addedByHelper = task != null && task.id in addedByHelper,
        private = sent?.private == true,
        anchored = task?.anchored == true,
        movesDayOrTime = sent != null && task != null && (sent.date != task.date || sent.time != task.time),
    )
}
