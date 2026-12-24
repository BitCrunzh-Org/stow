// The frame around the helper view's areas (slice 005 AC-22): the areas and which actions are shown.
@file:Suppress("ktlint:standard:filename")

package app.stow.client.helper

import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperTaskDto
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.HelperAction
import app.stow.domain.helper.HelperRules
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
    /** Whether the helper may do [action] by their [connection], to [task] when it is on one. */
    fun allows(
        action: HelperAction,
        connection: HelperConnectionResponse,
        task: HelperTaskDto? = null,
    ): Boolean =
        HelperRules.allows(
            action,
            HelperAccess(connection.permissions.toSet(), connection.setupUntil, pausedUntil = null),
            TaskFacts(
                addedByHelper = task?.addedByHelper == true,
                private = false,
                anchored = task?.anchored == true,
                movesDayOrTime = false,
            ),
            // The server names the setup rights only while they hold, so the browser's clock is not asked.
            now = Instant.DISTANT_PAST,
        )
}
