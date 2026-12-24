package app.stow.api.helper

import app.stow.domain.helper.AlertSettings
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable

/**
 * How the helper wants their alerts (spec 005 AC-37): the body of `PATCH /api/helper/alert-settings`, and in
 * [HelperPlan]. No field has a default, so that one left out is never set back unseen.
 */
@Serializable
data class AlertSettingsDto(
    val email: Boolean,
    /** Browser notifications. */
    val browser: Boolean,
    /** One summary a day at 08:00; false is each alert at once. */
    val daily: Boolean,
    /** Whole minutes in the user's time zone; the same as [quietEnd] for no quiet hours. */
    val quietStart: LocalTime,
    val quietEnd: LocalTime,
)

/** These settings as they are sent. */
fun AlertSettings.toDto(): AlertSettingsDto = AlertSettingsDto(email, browser, daily, quietStart, quietEnd)

/** The settings sent. */
fun AlertSettingsDto.toDomain(): AlertSettings = AlertSettings(email, browser, daily, quietStart, quietEnd)
