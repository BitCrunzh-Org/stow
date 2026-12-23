package app.stow.domain.helper

import app.stow.domain.helper.HelperAction.ADD_TASK
import app.stow.domain.helper.HelperAction.ANSWER_KEEPS_SLIDING
import app.stow.domain.helper.HelperAction.ANSWER_OTHER_CHECK_IN
import app.stow.domain.helper.HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME
import app.stow.domain.helper.HelperAction.CHANGE_OTHER_PLAN_SETTINGS
import app.stow.domain.helper.HelperAction.CHANGE_REMINDER_SETTINGS
import app.stow.domain.helper.HelperAction.CHANGE_VIEW_SETTINGS
import app.stow.domain.helper.HelperAction.DELETE_TASK
import app.stow.domain.helper.HelperAction.EDIT_OCCURRENCE
import app.stow.domain.helper.HelperAction.EDIT_TASK
import app.stow.domain.helper.HelperAction.MARK_DONE
import app.stow.domain.helper.HelperAction.MARK_SKIPPED
import app.stow.domain.helper.HelperAction.MARK_SUBTASK
import app.stow.domain.helper.HelperAction.MOVE_BY_HAND
import app.stow.domain.helper.HelperAction.POSTPONE_REMINDER
import app.stow.domain.helper.HelperAction.POSTPONE_TO_ANOTHER_DAY
import app.stow.domain.helper.HelperAction.PUSH_REST_OF_TODAY
import app.stow.domain.helper.HelperAction.REPLAN_EXPIRED
import app.stow.domain.helper.HelperAction.UNANCHOR
import app.stow.domain.helper.HelperAction.UNDO_MOVES
import app.stow.domain.helper.PermissionPreset.CO_PLANNER
import app.stow.domain.helper.PermissionPreset.FULL_SUPPORT
import app.stow.domain.helper.PermissionPreset.SEE_ONLY
import app.stow.domain.helper.PermissionPreset.SUPPORT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * Slice 005 T-2 one rule per helper action (spec 005 AC-10, and AC-30 to
 * AC-34, AC-39 and AC-47 as far as they say which permission an action needs;
 * plan 005 "Rules" and "Test strategy": every preset against every action).
 *
 * Expected API. Plan 005 gives `HelperRules.allows(action, access, taskFacts)`
 * and the four facts. `shared/domain` cannot see the API's `Action`, so the
 * action is a domain enum, fixed here; the server maps each API action to it.
 * [HelperAccess] only knows its permissions at a given time, so `now` is
 * passed as well:
 *
 *     enum class HelperAction { ... }   // the constants imported above
 *     data class TaskFacts(
 *         val addedByHelper: Boolean,   // added by this helper
 *         val private: Boolean,         // is private, or the action would make it so
 *         val anchored: Boolean,
 *         val movesDayOrTime: Boolean,  // the edit changes the task's day or time
 *     )
 *     object HelperRules {
 *         fun allows(
 *             action: HelperAction, access: HelperAccess, taskFacts: TaskFacts, now: Instant,
 *         ): Boolean
 *     }
 */
class HelperRulesTest {
    private val now = Instant.parse("2026-12-14T18:00:00Z")

    /** Tasks as the helper meets them; all shared and movable unless they say otherwise. */
    private val usersTask =
        TaskFacts(addedByHelper = false, private = false, anchored = false, movesDayOrTime = false)
    private val ownTask = usersTask.copy(addedByHelper = true)

    private val everything = Permission.entries.toSet()

    private fun access(permissions: Set<Permission>) = HelperAccess(permissions = permissions, setupRightsUntil = null, pausedUntil = null)

    private fun allows(
        action: HelperAction,
        permissions: Set<Permission>,
        facts: TaskFacts = usersTask,
    ): Boolean = HelperRules.allows(action, access(permissions), facts, now)

    /** The presets that may do each action to a shared, movable task the user added. */
    private val onUsersTask: Map<HelperAction, Set<PermissionPreset>> =
        mapOf(
            ADD_TASK to setOf(SUPPORT, CO_PLANNER, FULL_SUPPORT),
            EDIT_TASK to setOf(CO_PLANNER, FULL_SUPPORT),
            EDIT_OCCURRENCE to setOf(CO_PLANNER, FULL_SUPPORT),
            DELETE_TASK to setOf(CO_PLANNER, FULL_SUPPORT),
            MOVE_BY_HAND to setOf(CO_PLANNER, FULL_SUPPORT),
            POSTPONE_TO_ANOTHER_DAY to setOf(CO_PLANNER, FULL_SUPPORT),
            REPLAN_EXPIRED to setOf(CO_PLANNER, FULL_SUPPORT),
            UNDO_MOVES to setOf(CO_PLANNER, FULL_SUPPORT),
            ANSWER_KEEPS_SLIDING to setOf(SUPPORT, CO_PLANNER, FULL_SUPPORT),
            MARK_DONE to setOf(FULL_SUPPORT),
            MARK_SKIPPED to setOf(FULL_SUPPORT),
            MARK_SUBTASK to setOf(FULL_SUPPORT),
            CHANGE_CAPACITY_HOURS_OR_BUSY_TIME to setOf(FULL_SUPPORT),
            CHANGE_OTHER_PLAN_SETTINGS to setOf(FULL_SUPPORT),
            CHANGE_VIEW_SETTINGS to setOf(FULL_SUPPORT),
            CHANGE_REMINDER_SETTINGS to setOf(FULL_SUPPORT),
            PUSH_REST_OF_TODAY to emptySet(),
            UNANCHOR to emptySet(),
            POSTPONE_REMINDER to emptySet(),
            ANSWER_OTHER_CHECK_IN to emptySet(),
        )

    private val editing = setOf(EDIT_TASK, EDIT_OCCURRENCE, DELETE_TASK)

    @Test
    fun `AC-10 the table names every helper action`() {
        assertEquals(HelperAction.entries.toSet(), onUsersTask.keys)
    }

    @Test
    fun `AC-10 every preset against every action on a task the user added`() {
        for ((action, presets) in onUsersTask) {
            for (preset in PermissionPreset.entries) {
                assertEquals(preset in presets, allows(action, preset.permissions), "$preset $action")
            }
        }
    }

    @Test
    fun `AC-10 every preset against every action on a task the helper added`() {
        for ((action, presets) in onUsersTask) {
            val expected = if (action in editing) presets + SUPPORT else presets
            for (preset in PermissionPreset.entries) {
                assertEquals(preset in expected, allows(action, preset.permissions, ownTask), "$preset $action")
            }
        }
    }

    @Test
    fun `AC-10 a helper without any permission may do nothing`() {
        for (action in HelperAction.entries) {
            assertFalse(allows(action, emptySet(), ownTask), "$action")
        }
    }

    @Test
    fun `AC-10 switching one permission off in Full support stops exactly its own actions`() {
        val actionsOf =
            mapOf(
                Permission.ADD_TASKS to setOf(ADD_TASK),
                Permission.MOVE_TASKS to setOf(MOVE_BY_HAND, POSTPONE_TO_ANOTHER_DAY, REPLAN_EXPIRED, UNDO_MOVES),
                Permission.ANSWER_SLIDING to setOf(ANSWER_KEEPS_SLIDING),
                Permission.MARK to setOf(MARK_DONE, MARK_SKIPPED, MARK_SUBTASK),
                Permission.CHANGE_CAPACITY to setOf(CHANGE_CAPACITY_HOURS_OR_BUSY_TIME),
                Permission.CHANGE_SETTINGS to
                    setOf(CHANGE_OTHER_PLAN_SETTINGS, CHANGE_VIEW_SETTINGS, CHANGE_REMINDER_SETTINGS),
            )
        val full = FULL_SUPPORT.permissions
        val before = HelperAction.entries.filter { allows(it, full) }.toSet()

        for ((permission, actions) in actionsOf) {
            val after = HelperAction.entries.filter { allows(it, full - permission) }.toSet()

            assertEquals(actions, before - after, "stopped without $permission")
        }
    }

    @Test
    fun `AC-30 with only tasks they added a helper edits and deletes those and no others`() {
        val onlyAdded = setOf(Permission.SEE_PLAN, Permission.EDIT_ADDED)
        for (action in editing) {
            assertTrue(allows(action, onlyAdded, ownTask), "$action on a task the helper added")
            assertFalse(allows(action, onlyAdded, usersTask), "$action on a task the user added")
        }
    }

    @Test
    fun `AC-30 adding tasks does not by itself give the right to edit them afterwards`() {
        for (action in editing) {
            assertFalse(allows(action, setOf(Permission.SEE_PLAN, Permission.ADD_TASKS), ownTask), "$action")
        }
    }

    @Test
    fun `AC-30 a helper can never do anything to a private task or make one private`() {
        val onOneTask =
            editing +
                setOf(
                    ADD_TASK,
                    MOVE_BY_HAND,
                    POSTPONE_TO_ANOTHER_DAY,
                    REPLAN_EXPIRED,
                    ANSWER_KEEPS_SLIDING,
                    MARK_DONE,
                    MARK_SKIPPED,
                    MARK_SUBTASK,
                    UNANCHOR,
                    POSTPONE_REMINDER,
                )
        for (action in onOneTask) {
            assertFalse(allows(action, everything, usersTask.copy(private = true)), "$action on a private task")
            assertFalse(allows(action, everything, ownTask.copy(private = true)), "$action on an own private task")
        }
    }

    @Test
    fun `AC-31 a helper who may edit but not move tasks cannot move or undo`() {
        val editor = setOf(Permission.SEE_PLAN, Permission.EDIT_ADDED, Permission.EDIT_ALL)
        for (action in setOf(MOVE_BY_HAND, POSTPONE_TO_ANOTHER_DAY, REPLAN_EXPIRED, UNDO_MOVES)) {
            assertFalse(allows(action, editor, ownTask), "$action")
        }
    }

    @Test
    fun `AC-32 no permission lets a helper move an Anchored task or undo it to another place`() {
        val moving = setOf(MOVE_BY_HAND, POSTPONE_TO_ANOTHER_DAY, REPLAN_EXPIRED, UNDO_MOVES)
        for (action in moving) {
            for (facts in listOf(usersTask, ownTask)) {
                val anchored = facts.copy(anchored = true, movesDayOrTime = true)

                assertTrue(allows(action, everything, facts), "$action on a movable task")
                assertFalse(allows(action, everything, anchored), "$action on an Anchored task")
            }
        }
    }

    @Test
    fun `AC-32 no permission lets a helper unanchor a task`() {
        assertFalse(allows(UNANCHOR, everything, usersTask.copy(anchored = true)))
        assertFalse(allows(UNANCHOR, everything, ownTask.copy(anchored = true)))
    }

    @Test
    fun `AC-32 a helper who may edit the task can change its day or time in the form also when Anchored`() {
        for (anchored in listOf(false, true)) {
            val users = usersTask.copy(anchored = anchored, movesDayOrTime = true)
            val own = ownTask.copy(anchored = anchored, movesDayOrTime = true)

            // Support may not move tasks, but may edit the ones the helper added (OQ-5 item 2).
            assertTrue(allows(EDIT_TASK, SUPPORT.permissions, own), "Support own task anchored=$anchored")
            assertFalse(allows(EDIT_TASK, SUPPORT.permissions, users), "Support user task anchored=$anchored")
            assertTrue(allows(EDIT_TASK, CO_PLANNER.permissions, users), "Co-planner anchored=$anchored")
            assertFalse(allows(EDIT_TASK, SEE_ONLY.permissions, own), "See only anchored=$anchored")
        }
    }

    @Test
    fun `AC-32 an Anchored task can still be added and deleted and marked with permission`() {
        for (action in setOf(ADD_TASK, DELETE_TASK, MARK_DONE, MARK_SKIPPED, MARK_SUBTASK)) {
            assertTrue(allows(action, FULL_SUPPORT.permissions, usersTask.copy(anchored = true)), "$action")
        }
    }

    @Test
    fun `AC-33 capacity and the other settings each need their own permission`() {
        val otherSettings = setOf(CHANGE_OTHER_PLAN_SETTINGS, CHANGE_VIEW_SETTINGS, CHANGE_REMINDER_SETTINGS)

        assertTrue(allows(CHANGE_CAPACITY_HOURS_OR_BUSY_TIME, setOf(Permission.CHANGE_CAPACITY)))
        assertFalse(allows(CHANGE_CAPACITY_HOURS_OR_BUSY_TIME, setOf(Permission.CHANGE_SETTINGS)))
        for (action in otherSettings) {
            assertTrue(allows(action, setOf(Permission.CHANGE_SETTINGS)), "$action")
            assertFalse(allows(action, setOf(Permission.CHANGE_CAPACITY)), "$action")
        }
    }

    @Test
    fun `AC-34 a helper pushes the day only when the user has turned it on`() {
        for (preset in PermissionPreset.entries) {
            assertFalse(allows(PUSH_REST_OF_TODAY, preset.permissions), "$preset")
            assertTrue(allows(PUSH_REST_OF_TODAY, preset.permissions + Permission.PUSH_DAY), "$preset with push on")
        }
    }

    @Test
    fun `AC-39 answering keeps sliding is enough without the right to edit the task`() {
        val answers = setOf(Permission.SEE_PLAN, Permission.ANSWER_SLIDING)

        assertTrue(allows(ANSWER_KEEPS_SLIDING, answers, usersTask))
        assertFalse(allows(EDIT_TASK, answers, usersTask))
    }

    @Test
    fun `AC-14 setup rights allow adding and editing tasks and capacity and nothing else`() {
        val setup =
            HelperAccess(permissions = SEE_ONLY.permissions, setupRightsUntil = now + 24.hours, pausedUntil = null)
        // Deleting shares its permission with editing in the Helpers table; AC-14 does not mention it.
        val allowed =
            HelperAction.entries
                .filter { it != DELETE_TASK && HelperRules.allows(it, setup, usersTask, now) }
                .toSet()

        assertEquals(setOf(ADD_TASK, EDIT_TASK, EDIT_OCCURRENCE, CHANGE_CAPACITY_HOURS_OR_BUSY_TIME), allowed)
    }

    @Test
    fun `AC-14 a See only helper may change nothing once the setup rights have ended`() {
        val end = now + 24.hours
        val setup = HelperAccess(permissions = SEE_ONLY.permissions, setupRightsUntil = end, pausedUntil = null)

        for (action in HelperAction.entries) {
            assertFalse(HelperRules.allows(action, setup, ownTask, end), "$action")
        }
    }

    @Test
    fun `AC-15 no action is allowed during a pause whatever the permissions and setup rights`() {
        val paused =
            HelperAccess(permissions = everything, setupRightsUntil = now + 24.hours, pausedUntil = now + 7.days)

        for (action in HelperAction.entries) {
            assertFalse(HelperRules.allows(action, paused, ownTask, now), "$action")
        }
    }

    @Test
    fun `AC-15 the actions are allowed again when the pause is over`() {
        val end = now + 7.days
        val paused = HelperAccess(permissions = SUPPORT.permissions, setupRightsUntil = null, pausedUntil = end)

        assertTrue(HelperRules.allows(ADD_TASK, paused, ownTask, end))
    }
}
