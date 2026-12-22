package app.stow.client.checkins

import app.stow.domain.CheckInKind
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/**
 * One check-in question to ask (spec 004 AC-17 … AC-20). [kind], [taskId] and
 * [date] are the key its answer is sent and stored under (`AnswerCheckIn`);
 * [occurrenceId] is the occurrence it is about (null for the day question or
 * when there is none); [notifyAt] is when it also comes as a notification,
 * null when it only shows quietly in Today.
 */
data class CheckInQuestion(
    val kind: CheckInKind,
    val taskId: String?,
    val date: LocalDate,
    val occurrenceId: String?,
    val notifyAt: Instant?,
)
