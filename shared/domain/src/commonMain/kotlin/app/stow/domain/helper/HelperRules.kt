package app.stow.domain.helper

import kotlin.time.Instant

/** Everything that can be asked for in a user's plan, as [HelperRules] sees it (spec 005 AC-10). */
enum class HelperAction {
    ADD_TASK,
    EDIT_TASK,
    EDIT_OCCURRENCE,
    DELETE_TASK,
    MOVE_BY_HAND,
    POSTPONE_TO_ANOTHER_DAY,
    REPLAN_EXPIRED,
    UNDO_MOVES,
    UNANCHOR,
    ANSWER_KEEPS_SLIDING,
    ANSWER_OTHER_CHECK_IN,
    MARK_DONE,
    MARK_SKIPPED,
    MARK_SUBTASK,
    POSTPONE_REMINDER,
    PUSH_REST_OF_TODAY,
    CHANGE_CAPACITY_HOURS_OR_BUSY_TIME,
    CHANGE_OTHER_PLAN_SETTINGS,
    CHANGE_VIEW_SETTINGS,
    CHANGE_REMINDER_SETTINGS,
}

/**
 * What [HelperRules] needs to know about the task an action is on. An action
 * that is not on a task, such as changing settings, has all four false.
 */
data class TaskFacts(
    /** This helper added the task. */
    val addedByHelper: Boolean,
    /** The task is private, or the action would make it private. */
    val private: Boolean,
    val anchored: Boolean,
    /**
     * The action changes the task's day or time. No rule depends on it today:
     * whoever may edit a task may change both in its form, also when Anchored
     * (AC-32), and the move actions are refused for every Anchored task.
     */
    val movesDayOrTime: Boolean,
)

/** Which actions a helper may do (spec 005 AC-10, AC-30 to AC-34). The server asks before every one. */
object HelperRules {
    /**
     * Whether a helper with [access] may do [action] at [now] to the task that
     * [taskFacts] describes. The `when` has no `else`, so a new action cannot
     * reach helpers before it has a rule here.
     */
    fun allows(
        action: HelperAction,
        access: HelperAccess,
        taskFacts: TaskFacts,
        now: Instant,
    ): Boolean {
        if (taskFacts.private) return false
        val permissions = access.effective(now)
        return when (action) {
            HelperAction.ADD_TASK -> Permission.ADD_TASKS in permissions

            HelperAction.EDIT_TASK,
            HelperAction.EDIT_OCCURRENCE,
            -> mayEdit(permissions, taskFacts)

            // Setup rights cover adding and editing only (AC-14), so deleting needs a chosen permission.
            HelperAction.DELETE_TASK -> mayEdit(permissions intersect access.permissions, taskFacts)

            // A helper never moves an Anchored task (AC-32).
            HelperAction.MOVE_BY_HAND,
            HelperAction.POSTPONE_TO_ANOTHER_DAY,
            HelperAction.REPLAN_EXPIRED,
            HelperAction.UNDO_MOVES,
            -> Permission.MOVE_TASKS in permissions && !taskFacts.anchored

            HelperAction.ANSWER_KEEPS_SLIDING -> Permission.ANSWER_SLIDING in permissions

            HelperAction.MARK_DONE,
            HelperAction.MARK_SKIPPED,
            HelperAction.MARK_SUBTASK,
            -> Permission.MARK in permissions

            HelperAction.PUSH_REST_OF_TODAY -> Permission.PUSH_DAY in permissions

            HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME -> Permission.CHANGE_CAPACITY in permissions

            HelperAction.CHANGE_OTHER_PLAN_SETTINGS,
            HelperAction.CHANGE_VIEW_SETTINGS,
            HelperAction.CHANGE_REMINDER_SETTINGS,
            -> Permission.CHANGE_SETTINGS in permissions

            // Only the user does these, whatever the helper's permissions.
            HelperAction.UNANCHOR,
            HelperAction.POSTPONE_REMINDER,
            HelperAction.ANSWER_OTHER_CHECK_IN,
            -> false
        }
    }

    private fun mayEdit(
        permissions: Set<Permission>,
        taskFacts: TaskFacts,
    ): Boolean =
        Permission.EDIT_ALL in permissions ||
            (Permission.EDIT_ADDED in permissions && taskFacts.addedByHelper)
}
