package app.stow.client.helper

import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperPlan
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** What the web app has of the plan of the user the helper helps (slice 005 AC-21). */
sealed interface HelperPlanState {
    /** No answer yet, or nobody is signed in. */
    data object Loading : HelperPlanState

    /** The server cannot be reached and there is no plan to show. */
    data object Unreachable : HelperPlanState

    /** The helper helps nobody now; [waiting] when the user has not settled what the helper asked for. */
    data class NotConnected(
        val waiting: Boolean,
    ) : HelperPlanState

    /** The user has paused the helper (AC-15). */
    data class Paused(
        val until: LocalDate,
    ) : HelperPlanState

    data object NotAllowed : HelperPlanState

    /**
     * The [plan] as it was at [fetchedAt], when the server last sent or confirmed it. [unreachable] when the last
     * try since then got no answer.
     */
    data class Shown(
        val connection: HelperConnectionResponse,
        val plan: HelperPlan,
        val fetchedAt: Instant,
        val unreachable: Boolean,
    ) : HelperPlanState
}
