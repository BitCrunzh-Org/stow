package app.stow.api

import app.stow.domain.CheckIn
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.TaskId
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * An answered or dismissed check-in on the wire (spec 004 AC-17 to AC-20).
 * A null [answer] means dismissed. The DTO itself accepts any answer for any
 * kind, so the server can refuse a wrong one with `400 invalid_actions`;
 * [toDomain] refuses it. Holds only a task id, a date and enums.
 */
@Serializable
data class CheckInDto(
    val kind: CheckInKind,
    val taskId: String? = null,
    val date: LocalDate,
    val answer: CheckInAnswer? = null,
) {
    /** True when the question was dismissed without an answer. */
    val dismissed: Boolean get() = answer == null
}

fun CheckIn.toDto(): CheckInDto = CheckInDto(kind = kind, taskId = taskId?.value, date = date, answer = answer)

/** The domain check-in; throws [IllegalArgumentException] for an answer or task id that does not fit the kind. */
fun CheckInDto.toDomain(): CheckIn = CheckIn(kind = kind, taskId = taskId?.let(::TaskId), date = date, answer = answer)

/** Whether this action's task id and answer fit its kind, as [CheckIn] requires (spec 004 AC-17 to AC-20). */
fun Action.AnswerCheckIn.fitsKind(): Boolean = kind.fits(taskId != null, answer)
