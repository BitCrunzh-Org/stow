package app.stow.domain.helper

import kotlin.time.Instant

/**
 * What the user lets their helper do, now and for a while (spec 005 AC-14,
 * AC-15). [permissions] are the ones the user has chosen. Temporary setup
 * rights hold until [setupRightsUntil] (null: none, or setup is done) and a
 * pause holds until [pausedUntil] (null: not paused); both ends are exclusive.
 * Whoever gives setup rights sets their end to at most 24 hours later.
 */
data class HelperAccess(
    val permissions: Set<Permission>,
    val setupRightsUntil: Instant?,
    val pausedUntil: Instant?,
) {
    /**
     * The permissions that hold at [now]: none during a pause, otherwise the
     * chosen ones and any setup rights. Ask [HelperRules] whether an action is
     * allowed, as setup rights do not cover deleting.
     */
    fun effective(now: Instant): Set<Permission> =
        when {
            pausedUntil != null && now < pausedUntil -> emptySet()
            setupRightsUntil != null && now < setupRightsUntil -> permissions + SETUP_RIGHTS
            else -> permissions
        }

    private companion object {
        /** Adding and editing tasks, capacity, waking hours and busy time (AC-14). */
        val SETUP_RIGHTS = setOf(Permission.ADD_TASKS, Permission.EDIT_ALL, Permission.CHANGE_CAPACITY)
    }
}
