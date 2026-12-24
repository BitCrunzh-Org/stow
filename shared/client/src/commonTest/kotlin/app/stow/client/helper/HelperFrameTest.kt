package app.stow.client.helper

import app.stow.domain.helper.HelperAction
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 005 T-6 (AC-22): the frame around the six areas.
 *
 * API chosen here, package `app.stow.client.helper`:
 * - `enum class HelperArea` in the order of the navigation, with `HelperArea.START`
 * - `object HelperActions` with
 *   `fun allows(action: HelperAction, permissions: Collection<Permission>, anchored: Boolean = false): Boolean`,
 *   from `HelperRules`. A button is shown only when it is true.
 *
 * Reading: the plan does not say who added a task, so EDIT_ADDED alone gives no Edit or Delete until T-11.
 */
class HelperFrameTest {
    private val moves =
        setOf(
            HelperAction.MOVE_BY_HAND,
            HelperAction.POSTPONE_TO_ANOTHER_DAY,
            HelperAction.REPLAN_EXPIRED,
            HelperAction.UNDO_MOVES,
        )
    private val support = setOf(HelperAction.ADD_TASK, HelperAction.ANSWER_KEEPS_SLIDING)
    private val coPlanner =
        support + moves + setOf(HelperAction.EDIT_TASK, HelperAction.EDIT_OCCURRENCE, HelperAction.DELETE_TASK)
    private val fullSupport =
        coPlanner +
            setOf(
                HelperAction.MARK_DONE,
                HelperAction.MARK_SKIPPED,
                HelperAction.MARK_SUBTASK,
                HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME,
                HelperAction.CHANGE_OTHER_PLAN_SETTINGS,
                HelperAction.CHANGE_VIEW_SETTINGS,
                HelperAction.CHANGE_REMINDER_SETTINGS,
            )

    private fun shown(
        permissions: Collection<Permission>,
        anchored: Boolean = false,
    ) = HelperAction.entries.filter { HelperActions.allows(it, permissions, anchored) }.toSet()

    @Test
    fun `AC-22 the six areas are in order and the view opens on Attention`() {
        val names = listOf("ATTENTION", "PLAN", "TASKS", "STATISTICS", "CONNECTION", "USER_VIEW")
        assertEquals(names, HelperArea.entries.map { it.name })
        assertEquals(HelperArea.ATTENTION, HelperArea.START)
    }

    @Test
    fun `AC-22 only the actions the helper may do are there`() {
        val expected =
            mapOf(
                PermissionPreset.SEE_ONLY to emptySet(),
                PermissionPreset.SUPPORT to support,
                PermissionPreset.CO_PLANNER to coPlanner,
                PermissionPreset.FULL_SUPPORT to fullSupport,
            )
        PermissionPreset.entries.forEach { assertEquals(expected[it], shown(it.permissions), "$it") }
        val withPush = PermissionPreset.FULL_SUPPORT.permissions + Permission.PUSH_DAY
        assertEquals(fullSupport + HelperAction.PUSH_REST_OF_TODAY, shown(withPush))
        assertEquals(emptySet(), shown(emptyList()))
    }

    @Test
    fun `AC-22 an anchored task has no action that moves it`() {
        val permissions = PermissionPreset.FULL_SUPPORT.permissions
        assertEquals(fullSupport - moves, shown(permissions, anchored = true))
    }
}
