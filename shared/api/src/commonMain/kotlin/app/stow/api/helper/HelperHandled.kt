package app.stow.api.helper

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * The body of `POST /api/helper/handled` (spec 005 AC-23, AC-36): what the helper marks Handled ("Håndteret"), at
 * least one thing. All of it is marked together or none of it, and it changes nothing in the user's plan.
 */
@Serializable
data class HandledRequest(
    /** The ids of alerts, as in [HelperAlertDto]. */
    val alerts: List<Long> = emptyList(),
    /** Times of tasks on the waiting list. */
    val waiting: List<HandledTaskDto> = emptyList(),
    /** Times of tasks that keep sliding. */
    val sliding: List<HandledTaskDto> = emptyList(),
)

/** One time of a task, named as everywhere by its task and [repeatDate]. */
@Serializable
data class HandledTaskDto(
    val taskId: String,
    val repeatDate: LocalDate,
)
