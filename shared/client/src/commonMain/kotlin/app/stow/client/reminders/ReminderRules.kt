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

/**
 * The rules of the *Views* "Reminders" table for Planned occurrences (spec 004
 * AC-4), kept inside waking hours (AC-5), with postponed reminders and the
 * phone's snoozes (AC-6). [snoozes] holds the snooze end of an occurrence id
 * on a date.
 */
internal class ReminderRules(
    private val user: UserSettings,
    private val reminders: ReminderSettings,
    private val zone: TimeZone,
    private val snoozes: Map<Pair<String, LocalDate>, LocalTime> = emptyMap(),
) {
    private val waking = WakingWindow(user.wakingHours, zone)

    /**
     * The notifications of one Planned [occurrence] of [task], before the
     * window and cap. A fixed-time occurrence the user placed outside waking
     * hours keeps all its notifications at their own times.
     */
    fun forOccurrence(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): List<PlannedNotification> {
        val own = ownReminder(occurrence, task)
        val all =
            when {
                task.timeMode == TimeMode.FIXED_TIME -> fixedTime(occurrence, task)
                task.type == TaskType.BIRTHDAY -> listOfNotNull(birthday(occurrence, task), own)
                else -> listOfNotNull(own)
            }
        val placedOutside =
            task.timeMode == TimeMode.FIXED_TIME &&
                (occurrence.time ?: task.time)?.let { waking.isOutside(occurrence.date, it) } == true
        return if (placedOutside) all else all.mapNotNull { waking.fit(it, occurrence.date) }
    }

    /** One bundle per day with at least one Planned task open for the day; [planned] holds Planned rows only. */
    fun bundles(planned: List<Pair<OccurrenceDto, TaskDto>>): List<PlannedNotification> =
        planned
            .filter { (_, task) -> task.timeMode == TimeMode.OPEN_FOR_DAY }
            .groupingBy { (occurrence, _) -> occurrence.date }
            .eachCount()
            .mapNotNull { (date, count) ->
                val bundle =
                    PlannedNotification(
                        id = "bundle/$date",
                        at = instant(date, reminders.bundleTime),
                        kind = NotificationKind.DAILY_BUNDLE,
                        actions = OPEN,
                        occurrenceId = null,
                        count = count,
                        textKey = NotificationTextKey.BUNDLE_COUNT,
                    )
                waking.fit(bundle, date)
            }

    /**
     * At the occurrence's time minus "remind before", or at its postponed time
     * as is (AC-6), then gentle repeats from there up to the end of the grace
     * period after the due (postponed) time and the duration, the one changed
     * for this time counting.
     */
    private fun fixedTime(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): List<PlannedNotification> {
        val time = occurrence.time ?: task.time ?: return emptyList()
        val postponed = occurrence.postponedTo?.let { instant(occurrence.date, it) }
        val due = postponed ?: instant(occurrence.date, time)
        val first = postponed ?: (due - task.remindBefore.offset)
        val duration = (occurrence.overrides?.durationMinutes ?: task.durationMinutes).minutes
        val graceEnd = due + duration + user.gracePeriod
        val repeats =
            (1..reminders.gentleRepeats)
                .map { n -> n to first + GENTLE_REPEAT_GAP * n }
                .filter { (_, at) -> at <= graceEnd }
                .map { (n, at) -> notification(occurrence, task, NotificationKind.GENTLE_REPEAT, at, n) }
        return listOf(notification(occurrence, task, NotificationKind.FIXED_TIME, first)) + repeats
    }

    /**
     * At the own reminder changed for this time, else the task's, on the
     * occurrence's day; no repeats. A snooze of the occurrence on that day
     * moves it to the snooze end (AC-6).
     */
    private fun ownReminder(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): PlannedNotification? {
        val own = occurrence.overrides?.ownReminder ?: task.ownReminder ?: return null
        val time = snoozes[occurrence.id to occurrence.date] ?: own
        val at = instant(occurrence.date, time)
        return notification(occurrence, task, NotificationKind.OWN_REMINDER, at)
    }

    /** At the start of that weekday's waking hours. */
    private fun birthday(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): PlannedNotification {
        val start = user.wakingHours.on(occurrence.date.dayOfWeek).start
        return notification(occurrence, task, NotificationKind.BIRTHDAY, instant(occurrence.date, start))
    }

    /** A birthday opens the app; every other task reminder has Done and Postpone. */
    private fun notification(
        occurrence: OccurrenceDto,
        task: TaskDto,
        kind: NotificationKind,
        at: Instant,
        index: Int = 0,
    ) = PlannedNotification(
        id = "${occurrence.id}/$kind/$index",
        at = at,
        kind = kind,
        actions = if (kind == NotificationKind.BIRTHDAY) OPEN else DONE_POSTPONE,
        occurrenceId = occurrence.id,
        textKey = taskTextKey(task, reminders),
    )

    private fun instant(
        date: LocalDate,
        time: LocalTime,
    ): Instant = LocalDateTime(date, time).toInstant(zone)
}
