package app.stow.api.helper

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * The answer to `GET /api/helpers/alerts` (spec 005 AC-40): the alerts helpers
 * were sent about the user's plan, newest first. [next] is as in
 * [HelperActivityResponse]. It holds task text and nicknames: never log it.
 */
@Serializable
data class SentAlertsResponse(
    val alerts: List<SentAlertDto>,
    val next: Long? = null,
)

/** One alert, as the helper got it, and how it went. */
@Serializable
data class SentAlertDto(
    val alert: HelperAlertDto,
    /** The helper's nickname when the alert was made; null when that is not known, for some older alerts. */
    val nickname: String?,
    /** When the helper marked it Handled. */
    val handledAt: Instant? = null,
)
