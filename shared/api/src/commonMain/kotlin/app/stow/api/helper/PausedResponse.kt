package app.stow.api.helper

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * All a helper gets while the user has paused them (spec 005 AC-15): the day
 * the pause ends, in the user's time zone, and no reason.
 */
@Serializable
data class PausedResponse(
    val result: String,
    val until: LocalDate,
) {
    companion object {
        const val PAUSED = "paused"
    }
}
