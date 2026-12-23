package app.stow.domain.helper

/** What a user can let their helper see and do (spec 005 AC-10; *Helpers* "Permissions"). */
enum class Permission {
    /** See the plan, its load and the user's view. */
    SEE_PLAN,

    /** See statistics, move history and the waiting list. */
    SEE_HISTORY,
    GET_ALERTS,
    ADD_TASKS,

    /** Edit and delete only the tasks the helper added. */
    EDIT_ADDED,

    /** Edit and delete all shared tasks; covers [EDIT_ADDED]. */
    EDIT_ALL,

    /** Move tasks, undo moves and place waiting or expired tasks. */
    MOVE_TASKS,

    /** Answer "This one keeps sliding". */
    ANSWER_SLIDING,

    /** Mark tasks done or skipped. */
    MARK,

    /** Change capacity, waking hours and busy time. */
    CHANGE_CAPACITY,

    /** Change the user's other settings, such as the follow-up level. */
    CHANGE_SETTINGS,

    /** Push the rest of the user's day. In no preset; only the user can turn it on. */
    PUSH_DAY,
}

/**
 * The four presets the user can offer (spec 005 AC-10), exactly the columns of
 * the table in *Helpers* "Permissions". The user can then switch single
 * permissions on or off.
 */
enum class PermissionPreset(
    val permissions: Set<Permission>,
) {
    SEE_ONLY(setOf(Permission.SEE_PLAN, Permission.SEE_HISTORY)),
    SUPPORT(
        SEE_ONLY.permissions +
            setOf(Permission.GET_ALERTS, Permission.ADD_TASKS, Permission.EDIT_ADDED, Permission.ANSWER_SLIDING),
    ),
    CO_PLANNER(
        SUPPORT.permissions - Permission.EDIT_ADDED + setOf(Permission.EDIT_ALL, Permission.MOVE_TASKS),
    ),
    FULL_SUPPORT(
        CO_PLANNER.permissions + setOf(Permission.MARK, Permission.CHANGE_CAPACITY, Permission.CHANGE_SETTINGS),
    ),
}
