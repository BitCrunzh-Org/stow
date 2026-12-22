package app.stow.api

import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable

/**
 * The user's reminder settings and follow-up level on the wire (spec 004
 * AC-3), kept on the server like view settings. Every default is the domain
 * default, and JSON that leaves a field out reads as its default. They hold
 * no text, so they can hold no task content.
 *
 * The DTO itself accepts any number of gentle repeats, so a stored or sent
 * value never fails to decode a whole feed; [toDomain] refuses one outside
 * 0 to 3, and the server refuses such an action with `400 invalid_actions`.
 */
@Serializable
data class ReminderSettingsDto(
    val bundleTime: LocalTime = ReminderSettings.DEFAULT_BUNDLE_TIME,
    val gentleRepeats: Int = 1,
    val showTitles: Boolean = true,
    val sound: ReminderSound = ReminderSound.DEFAULT,
    val anchoredThroughFocus: Boolean = false,
    val followUp: FollowUpLevel = FollowUpLevel.LIGHT,
    val openTaskReminders: Boolean = false,
)

fun ReminderSettings.toDto(): ReminderSettingsDto =
    ReminderSettingsDto(
        bundleTime = bundleTime,
        gentleRepeats = gentleRepeats,
        showTitles = showTitles,
        sound = sound,
        anchoredThroughFocus = anchoredThroughFocus,
        followUp = followUp,
        openTaskReminders = openTaskReminders,
    )

/** The domain settings; throws [IllegalArgumentException] for gentle repeats outside 0 to 3. */
fun ReminderSettingsDto.toDomain(): ReminderSettings =
    ReminderSettings(
        bundleTime = bundleTime,
        gentleRepeats = gentleRepeats,
        showTitles = showTitles,
        sound = sound,
        anchoredThroughFocus = anchoredThroughFocus,
        followUp = followUp,
        openTaskReminders = openTaskReminders,
    )
