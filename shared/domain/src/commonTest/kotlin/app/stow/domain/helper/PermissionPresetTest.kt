package app.stow.domain.helper

import app.stow.domain.helper.Permission.ADD_TASKS
import app.stow.domain.helper.Permission.ANSWER_SLIDING
import app.stow.domain.helper.Permission.CHANGE_CAPACITY
import app.stow.domain.helper.Permission.CHANGE_SETTINGS
import app.stow.domain.helper.Permission.EDIT_ADDED
import app.stow.domain.helper.Permission.EDIT_ALL
import app.stow.domain.helper.Permission.GET_ALERTS
import app.stow.domain.helper.Permission.MARK
import app.stow.domain.helper.Permission.MOVE_TASKS
import app.stow.domain.helper.Permission.PUSH_DAY
import app.stow.domain.helper.Permission.SEE_HISTORY
import app.stow.domain.helper.Permission.SEE_PLAN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-2 permissions and presets (spec 005 AC-10): exactly the table in
 * *Helpers* "Permissions".
 *
 * Expected API (plan 005 "Rules" names the types and the permissions; the
 * preset constants and the property `permissions` are fixed here):
 *
 *     enum class Permission { SEE_PLAN, SEE_HISTORY, ..., PUSH_DAY }
 *     enum class PermissionPreset { SEE_ONLY, SUPPORT, CO_PLANNER, FULL_SUPPORT }
 *         val permissions: Set<Permission>
 *
 * The table's "Edit and delete tasks: All" is [EDIT_ALL]. Whether such a preset
 * also lists [EDIT_ADDED] is not decided by the spec and makes no difference to
 * what the helper may do, so [table] leaves it out of the comparison there.
 */
class PermissionPresetTest {
    /** The preset as the table shows it: one value in the row "Edit and delete tasks". */
    private fun table(preset: PermissionPreset): Set<Permission> {
        val listed = preset.permissions
        return if (EDIT_ALL in listed) listed - EDIT_ADDED else listed
    }

    @Test
    fun `AC-10 the permissions are the twelve named in the plan`() {
        assertEquals(
            setOf(
                "SEE_PLAN",
                "SEE_HISTORY",
                "GET_ALERTS",
                "ADD_TASKS",
                "EDIT_ADDED",
                "EDIT_ALL",
                "MOVE_TASKS",
                "ANSWER_SLIDING",
                "MARK",
                "CHANGE_CAPACITY",
                "CHANGE_SETTINGS",
                "PUSH_DAY",
            ),
            Permission.entries.map { it.name }.toSet(),
        )
    }

    @Test
    fun `AC-10 there are four presets from See only to Full support`() {
        assertEquals(
            listOf("SEE_ONLY", "SUPPORT", "CO_PLANNER", "FULL_SUPPORT"),
            PermissionPreset.entries.map { it.name },
        )
    }

    @Test
    fun `AC-10 See only shows the plan and the history and nothing else`() {
        assertEquals(setOf(SEE_PLAN, SEE_HISTORY), table(PermissionPreset.SEE_ONLY))
    }

    @Test
    fun `AC-10 Support adds alerts and adding tasks and editing those and answering keeps sliding`() {
        assertEquals(
            setOf(SEE_PLAN, SEE_HISTORY, GET_ALERTS, ADD_TASKS, EDIT_ADDED, ANSWER_SLIDING),
            table(PermissionPreset.SUPPORT),
        )
    }

    @Test
    fun `AC-10 Co-planner edits all tasks and moves tasks`() {
        assertEquals(
            setOf(SEE_PLAN, SEE_HISTORY, GET_ALERTS, ADD_TASKS, EDIT_ALL, MOVE_TASKS, ANSWER_SLIDING),
            table(PermissionPreset.CO_PLANNER),
        )
    }

    @Test
    fun `AC-10 Full support also marks tasks and changes capacity and settings`() {
        assertEquals(
            setOf(
                SEE_PLAN,
                SEE_HISTORY,
                GET_ALERTS,
                ADD_TASKS,
                EDIT_ALL,
                MOVE_TASKS,
                ANSWER_SLIDING,
                MARK,
                CHANGE_CAPACITY,
                CHANGE_SETTINGS,
            ),
            table(PermissionPreset.FULL_SUPPORT),
        )
    }

    @Test
    fun `AC-10 pushing the day is off in every preset`() {
        for (preset in PermissionPreset.entries) {
            assertFalse(PUSH_DAY in preset.permissions, "$preset must not push the day")
        }
    }

    @Test
    fun `AC-10 only Support is limited to editing the tasks the helper added`() {
        val limited = PermissionPreset.entries.filter { EDIT_ADDED in it.permissions && EDIT_ALL !in it.permissions }

        assertEquals(listOf(PermissionPreset.SUPPORT), limited)
    }

    @Test
    fun `AC-10 each preset gives at least what the one before it gives`() {
        for ((smaller, larger) in PermissionPreset.entries.zipWithNext()) {
            // Editing all tasks covers editing the ones the helper added.
            val covered = larger.permissions + if (EDIT_ALL in larger.permissions) setOf(EDIT_ADDED) else emptySet()
            assertTrue(covered.containsAll(smaller.permissions), "$larger gives at least what $smaller gives")
        }
    }
}
