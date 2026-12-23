package app.stow.client.reminders

import app.stow.client.checkins.CheckInQuestion
import app.stow.client.checkins.CheckIns
import app.stow.client.checkins.MorningNote
import app.stow.client.checkins.morningNote
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInKind
import app.stow.domain.ReminderSettings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private val OPEN_ONLY = listOf(NotificationAction.OPEN)

/**
 * The morning note and the check-in questions as planned notifications (spec 004 AC-16, AC-17, AC-19,
 * AC-20; OQ-5, issue 180), before the window: one note per morning as [morningNote] gives it and one
 * notification per question [CheckIns.due] gives with a notify time, on each day from [now]'s date to the
 * date of [end]. "This one keeps sliding" has no notify time, so it never comes. They have Open only and
 * ids built from the day (note, end-of-day question) or the occurrence (appointment question) only.
 */
internal fun checkInNotifications(
    plan: ShownPlan,
    settings: ReminderSettings,
    zone: TimeZone,
    now: Instant,
    end: Instant,
): List<PlannedNotification> {
    val dates = datesBetween(now.toLocalDateTime(zone).date, end.toLocalDateTime(zone).date)
    val notes = dates.mapNotNull { date -> morningNote(plan, date, zone)?.let { noteOf(it, date) } }
    val questions =
        dates
            .flatMap { date -> CheckIns.due(plan, date, zone) }
            .mapNotNull { question -> questionOf(question, plan, settings) }
    return (notes + questions).distinctBy { it.id }
}

private fun datesBetween(
    first: LocalDate,
    last: LocalDate,
): List<LocalDate> = generateSequence(first) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= last }.toList()

private fun noteOf(
    note: MorningNote,
    date: LocalDate,
): PlannedNotification {
    val notification =
        PlannedNotification(
            id = "note/$date",
            at = note.at,
            kind = NotificationKind.MORNING_NOTE,
            actions = OPEN_ONLY,
            occurrenceId = null,
            textKey = NotificationTextKey.MORNING_NOTE,
            note = note,
        )
    return notification
}

/** The notification of [question], or null when it only shows quietly in Today. */
private fun questionOf(
    question: CheckInQuestion,
    plan: ShownPlan,
    settings: ReminderSettings,
): PlannedNotification? {
    val at = question.notifyAt
    return when {
        at == null -> null
        question.kind == CheckInKind.APPOINTMENT -> appointmentQuestion(question, at, plan, settings)
        question.kind == CheckInKind.DAY_FEELING -> dayQuestion(question, at, settings)
        else -> null
    }
}

/** About the Missed occurrence; a private task's question reads as a private task, unless titles are hidden. */
private fun appointmentQuestion(
    question: CheckInQuestion,
    at: Instant,
    plan: ShownPlan,
    settings: ReminderSettings,
): PlannedNotification? {
    val occurrenceId = question.occurrenceId ?: return null
    val task = plan.tasks.firstOrNull { it.id == question.taskId }
    val textKey =
        when {
            !settings.showTitles -> NotificationTextKey.QUESTION_HIDDEN
            task?.private == true -> NotificationTextKey.PRIVATE_TASK
            else -> NotificationTextKey.APPOINTMENT_QUESTION
        }
    val kind = NotificationKind.APPOINTMENT_QUESTION
    return question("$occurrenceId/$kind", at, kind, occurrenceId, textKey)
}

/** About no task; one per day. */
private fun dayQuestion(
    question: CheckInQuestion,
    at: Instant,
    settings: ReminderSettings,
): PlannedNotification {
    val shown = NotificationTextKey.DAY_FEELING_QUESTION
    val textKey = if (settings.showTitles) shown else NotificationTextKey.QUESTION_HIDDEN
    return question("day-feeling/${question.date}", at, NotificationKind.DAY_FEELING_QUESTION, null, textKey)
}

private fun question(
    id: String,
    at: Instant,
    kind: NotificationKind,
    occurrenceId: String?,
    textKey: NotificationTextKey,
) = PlannedNotification(
    id = id,
    at = at,
    kind = kind,
    actions = OPEN_ONLY,
    occurrenceId = occurrenceId,
    textKey = textKey,
)
