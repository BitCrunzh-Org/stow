package app.stow.api.helper

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable

/**
 * The answer to `GET /api/helper/push-preview` (spec 005 AC-34): what pushing
 * the rest of the user's day would do now, without where any task goes. It
 * holds task text: never log it.
 */
@Serializable
data class HelperPushPreview(
    /** The shared tasks a push would move. */
    val moving: List<HelperPushTaskDto>,
    /** How many private tasks it would move as well. */
    val privateMoving: Int,
    /** The shared Anchored tasks left today, which stay. Nothing tells of private ones. */
    val staying: List<HelperPushTaskDto>,
)

/** One time of a shared task in a [HelperPushPreview], with its [title] this time and its [time] before the push. */
@Serializable
data class HelperPushTaskDto(
    val taskId: String,
    val repeatDate: LocalDate,
    val title: String,
    val time: LocalTime?,
)
