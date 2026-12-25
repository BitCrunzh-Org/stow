package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.domain.CheckInKind
import app.stow.domain.coversEveryDay
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.HelperAction
import app.stow.domain.helper.HelperRules
import app.stow.domain.helper.TaskFacts
import app.stow.server.store.MoveRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.TaskHelperRows
import app.stow.server.store.TaskStore
import kotlin.time.Instant

/** What an action by a helper asks of [HelperRules]. */
internal class HelperRequest(
    /** Every one of these must allow all [facts]. */
    private val rules: List<HelperAction>,
    /** Unless empty, one of these must allow them as well. */
    private val anyOf: List<HelperAction>,
    /** The tasks the action names; null for one that is private, or that the user does not have. */
    val tasks: List<TaskDto?>,
    /** The facts of each of [tasks], or of the action alone when it names none. */
    private val facts: List<TaskFacts>,
) {
    /** Whether a helper with [access] may do it at [at]. */
    fun isAllowed(
        access: HelperAccess,
        at: Instant,
    ): Boolean {
        val allows = { rule: HelperAction -> facts.all { HelperRules.allows(rule, access, it, at) } }
        return rules.all(allows) && (anyOf.isEmpty() || anyOf.any(allows))
    }
}

/**
 * What [action] by [helperId] on the plan of [userId] asks for. A private task
 * is null here like an unknown one, so nothing about it can show in the answer.
 * Plan settings are those of [sentByHelper]. Inside the caller's transaction.
 */
internal fun helperRequestOf(
    action: Action,
    userId: Long,
    helperId: Long,
    tasks: TaskStore,
): HelperRequest {
    val asked = askedBy(action, userId)
    val named =
        asked.taskIds.map { id ->
            id?.let { tasks.getInTransaction(userId, it) }?.takeIf { !it.private }
        }
    val added = TaskHelperRows.addedBy(userId, helperId)
    return HelperRequest(
        rules = asked.rules + named.filterNotNull().flatMap { moreRulesFor(action, it) },
        anyOf = asked.anyOf,
        tasks = named,
        facts = named.ifEmpty { listOf(null) }.map { factsOf(action, it, added) },
    )
}

/** The rules for an action, and the id of each task it names: null for a move the user does not have. */
private class Asked(
    val rules: List<HelperAction>,
    val taskIds: List<String?> = emptyList(),
    val anyOf: List<HelperAction> = emptyList(),
) {
    constructor(rule: HelperAction, taskIds: List<String?> = emptyList()) : this(listOf(rule), taskIds)
    constructor(rule: HelperAction, taskId: String) : this(rule, listOf(taskId))
}

/**
 * What [action] is. Without `else`, as [HelperRules] is. Whoever may mark a
 * task done may also take that back (AC-49).
 */
@Suppress("CyclomaticComplexMethod") // one branch per kind of action, by design
private fun askedBy(
    action: Action,
    userId: Long,
): Asked =
    when (action) {
        is Action.AddTask -> Asked(HelperAction.ADD_TASK)
        is Action.EditTask -> Asked(HelperAction.EDIT_TASK, action.task.id)
        is Action.EditOccurrence -> Asked(HelperAction.EDIT_OCCURRENCE, action.taskId)
        is Action.DeleteTask -> Asked(HelperAction.DELETE_TASK, action.taskId)
        is Action.MoveByHand -> Asked(HelperAction.MOVE_BY_HAND, action.taskId)
        is Action.PostponeToAnotherDay -> Asked(HelperAction.POSTPONE_TO_ANOTHER_DAY, action.taskId)
        is Action.ReplanExpired -> Asked(HelperAction.REPLAN_EXPIRED, action.taskId)
        is Action.UndoMoves -> undoAsked(action, userId)
        is Action.Unanchor -> Asked(HelperAction.UNANCHOR, action.taskId)
        is Action.MarkDone -> Asked(HelperAction.MARK_DONE, action.taskId)
        is Action.UnmarkDone -> Asked(HelperAction.MARK_DONE, action.taskId)
        is Action.MarkSkipped -> Asked(HelperAction.MARK_SKIPPED, action.taskId)
        is Action.MarkSubtask -> Asked(HelperAction.MARK_SUBTASK, action.taskId)
        is Action.PostponeReminder -> Asked(HelperAction.POSTPONE_REMINDER, action.taskId)
        is Action.AnswerCheckIn -> Asked(checkInRule(action.kind), listOfNotNull(action.taskId))
        is Action.UpdatePlanSettings -> planSettingsAsked(action, userId)
        is Action.UpdateViewSettings -> Asked(HelperAction.CHANGE_VIEW_SETTINGS)
        is Action.UpdateReminderSettings -> Asked(HelperAction.CHANGE_REMINDER_SETTINGS)
        is Action.PushRestOfToday -> Asked(HelperAction.PUSH_REST_OF_TODAY)
    }

/** What changes decides (AC-33). When nothing does, or there is nothing stored yet, either permission is enough. */
private fun planSettingsAsked(
    action: Action.UpdatePlanSettings,
    userId: Long,
): Asked {
    val rules = PlanSettingsRows.get(userId)?.let(action.settings::rulesFrom).orEmpty()
    val either = listOf(HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME, HelperAction.CHANGE_OTHER_PLAN_SETTINGS)
    return Asked(rules.toList(), anyOf = if (rules.isEmpty()) either else emptyList())
}

/** Undoing a whole push needs what pushing does and names no task, as private ones may be among them (AC-34). */
private fun undoAsked(
    action: Action.UndoMoves,
    userId: Long,
): Asked =
    if (action.pushActionId == null) {
        Asked(HelperAction.UNDO_MOVES, taskIdsOf(action, userId))
    } else {
        Asked(HelperAction.PUSH_REST_OF_TODAY)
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
