// The frame around the helper view's areas (slice 005 AC-22): the areas and which actions are shown.
@file:Suppress("ktlint:standard:filename")

package app.stow.client.helper

import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.HelperAction
import app.stow.domain.helper.HelperRules
import app.stow.domain.helper.Permission
import app.stow.domain.helper.TaskFacts
import kotlin.time.Instant

/** The six areas of the helper view, in the order of the navigation. */
enum class HelperArea {
    ATTENTION,
    PLAN,
    TASKS,
    STATISTICS,
    CONNECTION,
    USER_VIEW,
    ;

    companion object {
        /** The area the view opens on. */
        val START = ATTENTION
    }
}

/** Which buttons the helper gets; the server checks every action again. */
object HelperActions {
    /**
     * Whether a helper with [permissions] may do [action], on a task that is [anchored] or not. The plan does not
     * say who added a task, so it counts as not added by the helper (until T-11).
     */
    fun allows(
        action: HelperAction,
        permissions: Collection<Permission>,
        anchored: Boolean = false,
    ): Boolean =
        HelperRules.allows(
            action,
            // The server has already counted a pause and setup rights in, so no moment matters here.
            HelperAccess(permissions.toSet(), setupRightsUntil = null, pausedUntil = null),
            TaskFacts(addedByHelper = false, private = false, anchored = anchored, movesDayOrTime = false),
            now = Instant.DISTANT_PAST,
        )
}
