package app.stow.client.reminders

import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.domain.RemindBefore
import app.stow.domain.ReminderSettings
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.UserSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** A gentle repeat comes this long after the one before (*Views* "Reminders"). */
private val GENTLE_REPEAT_GAP = 15.minutes

private val DONE_POSTPONE = listOf(NotificationAction.DONE, NotificationAction.POSTPONE)
private val OPEN = listOf(NotificationAction.OPEN)

/** How long before its time a fixed-time task reminds. */
internal val RemindBefore.offset: Duration
    get() =
        when (this) {
            RemindBefore.AT_TIME -> Duration.ZERO
            RemindBefore.MIN_5 -> 5.minutes
            RemindBefore.MIN_15 -> 15.minutes
            RemindBefore.MIN_30 -> 30.minutes
            RemindBefore.MIN_60 -> 60.minutes
        }

/** The rules of the *Views* "Reminders" table for Planned occurrences (spec 004 AC-4). */
internal class ReminderRules(
    private val user: UserSettings,
    private val reminders: ReminderSettings,
    private val zone: TimeZone,
) {
    /** The notifications of one Planned [occurrence] of [task], before the window and cap. */
    fun forOccurrence(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): List<PlannedNotification> =
        when {
            task.timeMode == TimeMode.FIXED_TIME -> fixedTime(occurrence, task)
            task.type == TaskType.BIRTHDAY -> listOfNotNull(birthday(occurrence), ownReminder(occurrence, task))
            else -> listOfNotNull(ownReminder(occurrence, task))
        }

    /** One bundle per day with at least one Planned task open for the day; [planned] holds Planned rows only. */
    fun bundles(planned: List<Pair<OccurrenceDto, TaskDto>>): List<PlannedNotification> =
        planned
            .filter { (_, task) -> task.timeMode == TimeMode.OPEN_FOR_DAY }
            .groupingBy { (occurrence, _) -> occurrence.date }
            .eachCount()
            .map { (date, count) ->
                PlannedNotification(
                    id = "bundle/$date",
                    at = instant(date, reminders.bundleTime),
                    kind = NotificationKind.DAILY_BUNDLE,
                    actions = OPEN,
                    occurrenceId = null,
                    count = count,
                )
            }

    /** At the occurrence's time minus "remind before", then gentle repeats up to the end of the grace period. */
    private fun fixedTime(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): List<PlannedNotification> {
        val time = occurrence.time ?: task.time ?: return emptyList()
        val due = instant(occurrence.date, time)
        val first = due - task.remindBefore.offset
        val graceEnd = due + user.gracePeriod
        val repeats =
            (1..reminders.gentleRepeats)
                .map { n -> n to first + GENTLE_REPEAT_GAP * n }
                .filter { (_, at) -> at <= graceEnd }
                .map { (n, at) -> notification(occurrence, NotificationKind.GENTLE_REPEAT, at, DONE_POSTPONE, n) }
        return listOf(notification(occurrence, NotificationKind.FIXED_TIME, first, DONE_POSTPONE)) + repeats
    }

    /** At the own reminder changed for this time, else the task's, on the occurrence's day; no repeats. */
    private fun ownReminder(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): PlannedNotification? {
        val time = occurrence.overrides?.ownReminder ?: task.ownReminder ?: return null
        return notification(occurrence, NotificationKind.OWN_REMINDER, instant(occurrence.date, time), DONE_POSTPONE)
    }

    /** At the start of that weekday's waking hours. */
    private fun birthday(occurrence: OccurrenceDto): PlannedNotification {
        val start = user.wakingHours.on(occurrence.date.dayOfWeek).start
        return notification(occurrence, NotificationKind.BIRTHDAY, instant(occurrence.date, start), OPEN)
    }

    private fun notification(
        occurrence: OccurrenceDto,
        kind: NotificationKind,
        at: Instant,
        actions: List<NotificationAction>,
        index: Int = 0,
    ) = PlannedNotification(
        id = "${occurrence.id}/$kind/$index",
        at = at,
        kind = kind,
        actions = actions,
        occurrenceId = occurrence.id,
    )

    private fun instant(
        date: LocalDate,
        time: LocalTime,
    ): Instant = LocalDateTime(date, time).toInstant(zone)
}
