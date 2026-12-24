package app.stow.api.helper

import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * An alert to the helper about a shared task (spec 005 AC-35, AC-36). It has
 * what the sentence of its [kind] names, and the app writes the sentence.
 * [title] is task text: never log it.
 */
@Serializable
data class HelperAlertDto(
    val id: Long,
    val kind: AlertKind,
    val taskId: String,
    /** Which time of the task it is about. */
    val repeatDate: LocalDate,
    /** The day, time and Done by date the alert names, as in `AlertFacts`; null when it names none. */
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val doneBy: LocalDate? = null,
    /** What that time of the task was called when the alert was made. */
    val title: String,
    val madeAt: Instant,
    /** When and why the alert closed; both null while it is open. */
    val closedAt: Instant? = null,
    val end: AlertEnd? = null,
)
