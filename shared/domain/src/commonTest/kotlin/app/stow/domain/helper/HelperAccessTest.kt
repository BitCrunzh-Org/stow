package app.stow.domain.helper

import app.stow.domain.helper.Permission.ADD_TASKS
import app.stow.domain.helper.Permission.CHANGE_CAPACITY
import app.stow.domain.helper.Permission.EDIT_ADDED
import app.stow.domain.helper.Permission.EDIT_ALL
import app.stow.domain.helper.Permission.SEE_HISTORY
import app.stow.domain.helper.Permission.SEE_PLAN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Slice 005 T-2 what a helper may do right now (spec 005 AC-14, AC-15; plan
 * 005 "Rules": `HelperAccess` has the permissions, setup rights until and
 * paused until, and `effective(now): Set<Permission>`, empty while paused).
 *
 * Expected API (the property names and `kotlin.time.Instant` are fixed here):
 *
 *     data class HelperAccess(
 *         val permissions: Set<Permission>,   // what the user has chosen
 *         val setupRightsUntil: Instant?,     // null: none given, or "Setup done" was tapped
 *         val pausedUntil: Instant?,          // null: not paused, or resumed early
 *     ) {
 *         fun effective(now: Instant): Set<Permission>
 *     }
 *
 * Both ends are the first moment the setup rights or the pause no longer hold.
 * The caller turns the pause's chosen day into a moment in the user's time
 * zone, as the domain reads neither clock nor account.
 *
 * Scenario: on Monday evening at 18:00 the user sets the plan up together with
 * the helper and gives temporary setup rights, which last 24 hours at most.
 */
class HelperAccessTest {
    private val mondayEvening = Instant.parse("2026-12-14T18:00:00Z")
    private val tuesdayEvening = mondayEvening + 24.hours

    private fun access(
        permissions: Set<Permission>,
        setupRightsUntil: Instant? = null,
        pausedUntil: Instant? = null,
    ) = HelperAccess(permissions = permissions, setupRightsUntil = setupRightsUntil, pausedUntil = pausedUntil)

    /** Editing all tasks covers the ones the helper added, so a set may or may not list both. */
    private fun Set<Permission>.simplified() = if (EDIT_ALL in this) this - EDIT_ADDED else this

    @Test
    fun `AC-10 without setup rights or a pause each preset gives exactly its permissions`() {
        for (preset in PermissionPreset.entries) {
            assertEquals(preset.permissions, access(preset.permissions).effective(mondayEvening), "$preset")
        }
    }

    @Test
    fun `AC-10 single permissions switched on or off by the user are what the helper has`() {
        val chosen = PermissionPreset.SUPPORT.permissions - ADD_TASKS + Permission.PUSH_DAY

        assertEquals(chosen, access(chosen).effective(mondayEvening))
    }

    @Test
    fun `AC-14 setup rights add adding and editing tasks and capacity to See only and nothing more`() {
        val seeOnly = access(PermissionPreset.SEE_ONLY.permissions, setupRightsUntil = tuesdayEvening)

        assertEquals(
            setOf(SEE_PLAN, SEE_HISTORY, ADD_TASKS, EDIT_ALL, CHANGE_CAPACITY),
            seeOnly.effective(mondayEvening).simplified(),
        )
    }

    @Test
    fun `AC-14 setup rights take away none of the chosen permissions`() {
        val setupRights = setOf(ADD_TASKS, EDIT_ALL, CHANGE_CAPACITY)
        for (preset in PermissionPreset.entries) {
            val during = access(preset.permissions, setupRightsUntil = tuesdayEvening).effective(mondayEvening)

            assertEquals((preset.permissions + setupRights).simplified(), during.simplified(), "$preset")
        }
    }

    @Test
    fun `AC-14 setup rights still hold one second before their 24 hours are over`() {
        val support = access(PermissionPreset.SUPPORT.permissions, setupRightsUntil = tuesdayEvening)

        assertEquals(
            (PermissionPreset.SUPPORT.permissions + EDIT_ALL + CHANGE_CAPACITY).simplified(),
            support.effective(tuesdayEvening - 1.seconds).simplified(),
        )
    }

    @Test
    fun `AC-14 only the chosen permissions are left when the 24 hours are over`() {
        val support = access(PermissionPreset.SUPPORT.permissions, setupRightsUntil = tuesdayEvening)

        assertEquals(PermissionPreset.SUPPORT.permissions, support.effective(tuesdayEvening))
        assertEquals(PermissionPreset.SUPPORT.permissions, support.effective(tuesdayEvening + 7.days))
    }

    @Test
    fun `AC-14 only the chosen permissions are left at once after Setup done`() {
        val setup = access(PermissionPreset.SUPPORT.permissions, setupRightsUntil = tuesdayEvening)
        val done = setup.copy(setupRightsUntil = null)

        assertEquals(PermissionPreset.SUPPORT.permissions, done.effective(mondayEvening + 1.hours))
    }

    @Test
    fun `AC-15 a paused helper has no permissions in any preset`() {
        for (preset in PermissionPreset.entries) {
            val paused = access(preset.permissions, pausedUntil = mondayEvening + 7.days)

            assertEquals(emptySet(), paused.effective(mondayEvening), "$preset")
        }
    }

    @Test
    fun `AC-15 a pause also holds back setup rights`() {
        val paused =
            access(
                PermissionPreset.SUPPORT.permissions,
                setupRightsUntil = tuesdayEvening,
                pausedUntil = mondayEvening + 7.days,
            )

        assertEquals(emptySet(), paused.effective(mondayEvening))
    }

    @Test
    fun `AC-15 the pause holds until the last second and then ends by itself`() {
        val end = mondayEvening + 7.days
        val paused = access(PermissionPreset.SUPPORT.permissions, pausedUntil = end)

        assertEquals(emptySet(), paused.effective(end - 1.seconds))
        assertEquals(PermissionPreset.SUPPORT.permissions, paused.effective(end))
    }

    @Test
    fun `AC-15 the chosen permissions are back at once when the user resumes early`() {
        val paused = access(PermissionPreset.SUPPORT.permissions, pausedUntil = mondayEvening + 7.days)
        val resumed = paused.copy(pausedUntil = null)

        assertEquals(PermissionPreset.SUPPORT.permissions, resumed.effective(mondayEvening + 1.days))
    }

    @Test
    fun `AC-15 setup rights that ran out during a pause do not come back after it`() {
        val end = mondayEvening + 7.days
        val access =
            access(PermissionPreset.SUPPORT.permissions, setupRightsUntil = tuesdayEvening, pausedUntil = end)

        assertEquals(PermissionPreset.SUPPORT.permissions, access.effective(end))
    }
}
