package app.stow.domain.helper

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 005 T-8 choosing what a helper may do (AC-6, AC-10, AC-11; OQ-5 no. 1).
 *
 * API chosen here, package `app.stow.domain.helper`:
 * - `fun Set<Permission>.with(permission: Permission, on: Boolean): Set<Permission>`: one switch; See the plan stays on
 * - `PermissionPreset.of(permissions: Set<Permission>): PermissionPreset?` on the companion: the preset the set equals
 */
class PermissionChoiceTest {
    @Test
    fun `AC-6 single permissions are switched on and off but See the plan stays on`() {
        val support = PermissionPreset.SUPPORT.permissions

        assertEquals(support + Permission.PUSH_DAY, support.with(Permission.PUSH_DAY, on = true))
        assertEquals(support - Permission.GET_ALERTS, support.with(Permission.GET_ALERTS, on = false))
        assertEquals(support, support.with(Permission.SEE_PLAN, on = false))
    }

    @Test
    fun `AC-10 a set is the preset it equals or none`() {
        PermissionPreset.entries.forEach { assertEquals(it, PermissionPreset.of(it.permissions)) }
        assertNull(PermissionPreset.of(PermissionPreset.FULL_SUPPORT.permissions + Permission.PUSH_DAY))
        assertNull(PermissionPreset.of(PermissionPreset.SUPPORT.permissions - Permission.ADD_TASKS))
    }

    @Test
    fun `AC-10 Support with editing all tasks and moving switched on is Co-planner`() {
        val switched =
            PermissionPreset.SUPPORT.permissions
                .with(Permission.EDIT_ALL, on = true)
                .with(Permission.MOVE_TASKS, on = true)

        assertEquals(PermissionPreset.CO_PLANNER, PermissionPreset.of(switched))
    }
}
