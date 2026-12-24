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
    ;

    companion object {
        /** The preset that lets a helper do exactly what [permissions] do, or null when none does. */
        fun of(permissions: Set<Permission>): PermissionPreset? {
            val covered = permissions.withCovered()
            return entries.find { it.permissions.withCovered() == covered }
        }
    }
}

/** These permissions with one switched [on] or off. See the plan stays on (spec 005 OQ-5 no. 1). */
fun Set<Permission>.with(
    permission: Permission,
    on: Boolean,
): Set<Permission> =
    when {
        on -> this + permission
        permission == Permission.SEE_PLAN -> this
        else -> this - permission
    }

/** These permissions and those they cover: whoever may edit all tasks may also edit the ones they added. */
fun Set<Permission>.withCovered(): Set<Permission> =
    when {
        Permission.EDIT_ALL in this -> this + Permission.EDIT_ADDED
        else -> this
    }
