package app.stow.domain.helper

import app.stow.domain.CheckIn
import app.stow.domain.FollowUpLevel
import app.stow.domain.Occurrence
import app.stow.domain.Task
import app.stow.domain.TaskId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** The five alerts a helper can get (spec 005 AC-35). */
enum class AlertKind { LATE, NOT_DONE, WAITING, DONE_BY_AT_RISK, KEEPS_SLIDING }

/**
 * What an alert is about: ids, days and times, never task text. [repeatDate]
 * says which time of the task it is. [date], [time] and [doneBy] are the ones
 * the alert's text names, null when it names none: Late has [date] and [time],
 * Not done has [date], Done by at risk has [date] and [doneBy].
 */
data class AlertFacts(
    val kind: AlertKind,
    val taskId: TaskId,
    val repeatDate: LocalDate,
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val doneBy: LocalDate? = null,
)

/** A stored alert. [open] is false when it has closed or the helper marked it Handled. */
data class HelperAlert(
    val id: Long,
    val facts: AlertFacts,
    val open: Boolean,
)

/** An occurrence with its [repeatDate], which stays the same when the occurrence moves. */
data class AlertOccurrence(
    val repeatDate: LocalDate,
    val occurrence: Occurrence,
)

/**
 * Something the planner did that the helper may need to know. Late comes from
 * the time and Not done from an answer, so neither can be an event.
 */
data class AlertEvent(
    val kind: AlertKind,
    val taskId: TaskId,
    val repeatDate: LocalDate,
) {
    init {
        require(kind != AlertKind.LATE && kind != AlertKind.NOT_DONE) { "$kind is not an event of the planner" }
    }
}

/**
 * What [AlertRules] looks at. [lookedAt] is when the last look was; at first,
 * when the two were connected. [access] is null without a connection.
 * [occurrences] are as they are after the change, and [alerts] also holds the
 * closed and Handled ones. [events] and [answers] are those since the last look.
 */
data class AlertInput(
    val now: Instant,
    val lookedAt: Instant,
    val zone: TimeZone,
    val access: HelperAccess?,
    val followUp: FollowUpLevel,
    val tasks: List<Task>,
    val occurrences: List<AlertOccurrence>,
    val alerts: List<HelperAlert>,
    val events: List<AlertEvent> = emptyList(),
    val answers: List<CheckIn> = emptyList(),
)

/** Why an alert no longer holds (spec 005 AC-36). */
enum class AlertEnd {
    DONE,
    SKIPPED,

    /** The task left the day or time the alert names, also for the waiting list. */
    MOVED,

    /** The waiting task got a place. */
    PLACED,
    DONE_BY_CHANGED,
    CANCELLED,

    /** The task's day or Done by date went by. */
    EXPIRED,

    /** The task, or this time of it, is no longer in the plan. */
    DELETED,

    /** "This one keeps sliding" was answered or dismissed. */
    ANSWERED,
}

/** [alert] closes [at] this moment, which is when the server saw the change. */
data class AlertClosing(
    val alert: HelperAlert,
    val end: AlertEnd,
    val at: Instant,
)

/** The alerts to make and to close, and when to look again if nothing else happens (null: no need). */
data class AlertResult(
    val opened: List<AlertFacts>,
    val closed: List<AlertClosing>,
    val nextLook: Instant?,
)
