package app.stow.client.helper

import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperTaskDto
import app.stow.domain.helper.HelperAction
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Slice 005 T-6 (AC-22): the frame around the six areas.
 *
 * API chosen here, package `app.stow.client.helper`:
 * - `enum class HelperArea` in the order of the navigation, with `HelperArea.START`
 * - `object HelperActions` with
 *   `fun allows(action: HelperAction, connection: HelperConnectionResponse, task: HelperTaskDto? = null): Boolean`,
 *   from `HelperRules`. A button is shown only when it is true. (T-13 gave it the connection and the task.)
 *
 * Reading: the server sends `setupUntil` only while the setup rights hold, so the browser's clock is not asked.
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

    private val task = HelperPlanFixtures.task("task")

    private fun shown(
        permissions: Collection<Permission>,
        task: HelperTaskDto? = this.task,
        inSetup: Boolean = false,
    ): Set<HelperAction> {
        val connected = HelperPlanFixtures.connection(ConnectionState.CONNECTED)
        val until = if (inSetup) Instant.parse("2026-12-14T12:00:00Z") else null
        val connection = connected.copy(permissions = permissions.sorted(), setupUntil = until)
        return HelperAction.entries.filter { HelperActions.allows(it, connection, task) }.toSet()
    }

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
        assertEquals(fullSupport - moves, shown(permissions, task.copy(anchored = true)))
    }

    @Test
    fun `AC-30 with only tasks they added a helper edits and deletes those and no others`() {
        val edits = setOf(HelperAction.EDIT_TASK, HelperAction.EDIT_OCCURRENCE, HelperAction.DELETE_TASK)
        val support = PermissionPreset.SUPPORT.permissions
        assertEquals(this.support + edits, shown(support, task.copy(addedByHelper = true)))
        assertEquals(this.support, shown(support, task))
    }

    @Test
    fun `AC-14 setup rights show adding and editing but never deleting`() {
        val added = task.copy(addedByHelper = true)
        val setup =
            setOf(
                HelperAction.ADD_TASK,
                HelperAction.EDIT_TASK,
                HelperAction.EDIT_OCCURRENCE,
                HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME,
            )
        assertEquals(setup, shown(PermissionPreset.SEE_ONLY.permissions, added, inSetup = true))
        val chosen = setOf(Permission.SEE_PLAN, Permission.EDIT_ADDED)
        assertEquals(setup, shown(chosen, task, inSetup = true))
        assertEquals(setup + HelperAction.DELETE_TASK, shown(chosen, added, inSetup = true))
    }
}
