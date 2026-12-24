package app.stow.domain.helper

import app.stow.domain.CheckIn
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.IfNotDone
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/*
 * Shared scenario for the AlertRules tests: a week in December, where the user
 * is one hour ahead of UTC (a fixed offset, as Wasm has no named time zones).
 */

internal val MONDAY = LocalDate(2026, 12, 14)
internal val TUESDAY = LocalDate(2026, 12, 15)
internal val WEDNESDAY = LocalDate(2026, 12, 16)
internal val FRIDAY = LocalDate(2026, 12, 18)
internal val SATURDAY = LocalDate(2026, 12, 19)
internal val SUNDAY = LocalDate(2026, 12, 20)

internal val EIGHT = LocalTime(8, 0)
internal val TEN = LocalTime(10, 0)

internal val USER_ZONE: TimeZone = UtcOffset(hours = 1).asTimeZone()

/** This day at [hour]:[minute] where the user is. */
internal fun LocalDate.at(
    hour: Int,
    minute: Int = 0,
): Instant = atTime(hour, minute).toInstant(USER_ZONE)

/** The Support preset: it has both "Get alerts" and "Answer keeps sliding". */
internal val SUPPORT_ACCESS = access(PermissionPreset.SUPPORT.permissions)

internal fun access(
    permissions: Set<Permission>,
    pausedUntil: Instant? = null,
) = HelperAccess(permissions = permissions, setupRightsUntil = null, pausedUntil = pausedUntil)

/** Medicine at 08:00, Anchored, with Alert helper if late after two hours. */
internal fun medicine(
    id: String = "medicine",
    alertAfter: Duration? = 2.hours,
    private: Boolean = false,
    time: LocalTime? = EIGHT,
    timeMode: TimeMode = TimeMode.FIXED_TIME,
) = Task.create(
    id = TaskId(id),
    title = "Medicine",
    date = MONDAY,
    type = TaskType.DAILY_CARE,
    timeMode = timeMode,
    time = time,
    alertHelperAfter = alertAfter,
    private = private,
)

/** The dentist on Tuesday at 10:00, Anchored, with If not done on Tell the helper. */
internal fun dentist(
    ifNotDone: IfNotDone = IfNotDone.TELL_HELPER,
    private: Boolean = false,
) = Task.create(
    id = TaskId("dentist"),
    title = "Dentist",
    date = TUESDAY,
    type = TaskType.APPOINTMENT,
    time = TEN,
    ifNotDone = ifNotDone,
    private = private,
)

/** Sort old photos, movable and open for the day. */
internal fun photos(private: Boolean = false) =
    Task.create(id = TaskId("photos"), title = "Sort old photos", date = MONDAY, private = private)

/** The housing form, movable and open for the day, to be done by Friday. */
internal fun housingForm(
    doneBy: LocalDate? = FRIDAY,
    private: Boolean = false,
) = Task.create(
    id = TaskId("housing-form"),
    title = "Housing form",
    date = MONDAY,
    doneBy = doneBy,
    private = private,
)

/** The time of this task whose repeat date is [repeatDate], where it is now. */
internal fun Task.occurrence(
    repeatDate: LocalDate = this.date,
    date: LocalDate = repeatDate,
    time: LocalTime? = this.time,
    status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    postponedTo: LocalTime? = null,
) = AlertOccurrence(repeatDate, Occurrence(id, date, time, status, postponedTo = postponedTo))

/** The alert "Medicine at 08:00 isn't marked done yet." */
internal fun lateFacts(
    task: Task,
    repeatDate: LocalDate = MONDAY,
    date: LocalDate = repeatDate,
    time: LocalTime = EIGHT,
) = AlertFacts(AlertKind.LATE, task.id, repeatDate, date = date, time = time)

internal fun notDoneFacts() = AlertFacts(AlertKind.NOT_DONE, TaskId("dentist"), TUESDAY, date = TUESDAY)

internal fun waitingFacts() = AlertFacts(AlertKind.WAITING, TaskId("photos"), MONDAY)

internal fun atRiskFacts(): AlertFacts {
    val form = TaskId("housing-form")
    return AlertFacts(AlertKind.DONE_BY_AT_RISK, form, MONDAY, date = FRIDAY, doneBy = FRIDAY)
}

internal fun slidingFacts() = AlertFacts(AlertKind.KEEPS_SLIDING, TaskId("photos"), MONDAY)

internal fun AlertFacts.stored(open: Boolean = true) = HelperAlert(id = 1, facts = this, open = open)

/** "Did you go to the appointment?" about the dentist on Tuesday; null is dismissed. */
internal fun wentToDentist(answer: CheckInAnswer?): CheckIn {
    val dentist = TaskId("dentist")
    return CheckIn(CheckInKind.APPOINTMENT, dentist, TUESDAY, answer)
}

/** One look at one task, by default with the Support preset and on Monday from 07:00 to noon. */
@Suppress("LongParameterList")
internal fun look(
    task: Task?,
    vararg occurrences: AlertOccurrence,
    now: Instant = MONDAY.at(12),
    lookedAt: Instant = MONDAY.at(7),
    access: HelperAccess? = SUPPORT_ACCESS,
    followUp: FollowUpLevel = FollowUpLevel.LIGHT,
    alerts: List<HelperAlert> = emptyList(),
    events: List<AlertEvent> = emptyList(),
    answers: List<CheckIn> = emptyList(),
): AlertResult =
    AlertRules.look(
        AlertInput(
            now = now,
            lookedAt = lookedAt,
            zone = USER_ZONE,
            access = access,
            followUp = followUp,
            tasks = listOfNotNull(task),
            occurrences = occurrences.toList(),
            alerts = alerts,
            events = events,
            answers = answers,
        ),
    )
