package app.stow.client.reminders

import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.domain.BusyBlock
import app.stow.domain.ReminderSettings
import app.stow.domain.SLOT_GRID_MINUTES
import app.stow.domain.TimeMode
import app.stow.domain.WakingHours
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant

private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR

private val DONE_POSTPONE = listOf(NotificationAction.DONE, NotificationAction.POSTPONE)

/** Every start time on the planner's 30-minute grid, from 00:00. */
private val gridTimes: List<LocalTime> =
    (0 until MINUTES_PER_DAY step SLOT_GRID_MINUTES).map { LocalTime(it / MINUTES_PER_HOUR, it % MINUTES_PER_HOUR) }

private val LocalTime.minuteOfDay: Int get() = hour * MINUTES_PER_HOUR + minute

/** A span of minutes of the day: [start] included, [end] excluded. May end past midnight. */
private data class Span(
    val start: Int,
    val end: Int,
) {
    fun overlaps(other: Span): Boolean = start < other.end && other.start < end
}

/**
 * The planner's placement order (shared/planner `placementOrder`, slice 001
 * AC-15) as far as the phone's rows hold it: priority High, Normal, Low; the
 * nearest Done by date, none last (an occurrence that ignores it counts as
 * none); the most times moved; the lower energy (changed for this time first);
 * then the occurrence id, so the order does not depend on the row order (AC-8).
 */
private val openTaskOrder: Comparator<Pair<OccurrenceDto, TaskDto>> =
    compareByDescending<Pair<OccurrenceDto, TaskDto>> { (_, task) -> task.priority }
        .thenBy(nullsLast()) { (occurrence, task) -> if (occurrence.ignoresDoneBy) null else task.doneBy }
        .thenByDescending { (occurrence, _) -> occurrence.moveCount }
        .thenBy { (occurrence, task) -> occurrence.overrides?.energy ?: task.energy }
        .thenBy { (occurrence, _) -> occurrence.id }

/**
 * Reminders for tasks without a time (spec 004 AC-4a, AC-5, AC-8): pure, time
 * passed in. With "remind me of tasks without a time" on, each Planned task
 * open for the day with no own reminder (the task's or one for this time) gets
 * one notification at the start of a free 30-minute slot of its day.
 *
 * Slots lie on the planner's grid, start at or after the bundle time and the
 * start of that weekday's waking hours and end inside the waking hours. A
 * slot is taken, as in the planner's `blockedSpans`, by busy time on that
 * day to its end plus its rest after, by a Planned fixed-time occurrence
 * for its duration plus its task's rest after (edges may touch), and by an
 * earlier task of this kind. Tasks take the free slots in [openTaskOrder];
 * a task left without one gets no notification.
 *
 * Slots are handed out whatever the time is now, so a task keeps its slot
 * through the day; a notification whose slot starts at or before now is
 * dropped, and the task gets no later slot instead.
 */
internal class OpenTaskSlots(
    private val wakingHours: WakingHours,
    private val busy: List<BusyBlock>,
    private val reminders: ReminderSettings,
    private val zone: TimeZone,
) {
    /** The notifications for [planned], which holds Planned rows only. */
    fun notifications(
        planned: List<Pair<OccurrenceDto, TaskDto>>,
        now: Instant,
    ): List<PlannedNotification> {
        if (!reminders.openTaskReminders) return emptyList()
        return planned
            .groupBy { (occurrence, _) -> occurrence.date }
            .flatMap { (date, day) -> forDay(date, day, now) }
    }

    private fun forDay(
        date: LocalDate,
        day: List<Pair<OccurrenceDto, TaskDto>>,
        now: Instant,
    ): List<PlannedNotification> {
        val open =
            day
                .filter { (_, task) -> task.timeMode == TimeMode.OPEN_FOR_DAY }
                .filterNot { (occurrence, task) -> hasOwnReminder(occurrence, task) }
                .sortedWith(openTaskOrder)
        return open
            .zip(freeSlots(date, day)) { (occurrence, task), at ->
                PlannedNotification(
                    id = "${occurrence.id}/${NotificationKind.OPEN_TASK}/0",
                    at = at,
                    kind = NotificationKind.OPEN_TASK,
                    actions = DONE_POSTPONE,
                    occurrenceId = occurrence.id,
                    textKey = taskTextKey(task, reminders),
                )
            }.filter { it.at > now }
    }

    /** The starts of the free slots on [date], earliest first. */
    private fun freeSlots(
        date: LocalDate,
        day: List<Pair<OccurrenceDto, TaskDto>>,
    ): List<Instant> {
        val waking = wakingHours.on(date.dayOfWeek)
        val blocked = blockedSpans(date, day)
        return gridTimes
            .filter { it >= reminders.bundleTime && it >= waking.start }
            .map { Span(it.minuteOfDay, it.minuteOfDay + SLOT_GRID_MINUTES) }
            .filter { slot -> slot.end <= waking.end.minuteOfDay && blocked.none { it.overlaps(slot) } }
            .map { LocalDateTime(date, LocalTime(it.start / MINUTES_PER_HOUR, it.start % MINUTES_PER_HOUR)) }
            .map { it.toInstant(zone) }
    }

    /** Busy time on [date] and the Planned fixed-time occurrences in [day], each with its rest after. */
    private fun blockedSpans(
        date: LocalDate,
        day: List<Pair<OccurrenceDto, TaskDto>>,
    ): List<Span> {
        val busySpans =
            busy
                .filter { it.isOn(date) }
                .map { Span(it.start.minuteOfDay, it.end.minuteOfDay + it.restAfter.inWholeMinutes.toInt()) }
        val fixed =
            day
                .filter { (_, task) -> task.timeMode == TimeMode.FIXED_TIME }
                .mapNotNull { (occurrence, task) ->
                    val start = (occurrence.time ?: task.time)?.minuteOfDay ?: return@mapNotNull null
                    val duration = occurrence.overrides?.durationMinutes ?: task.durationMinutes
                    Span(start, start + duration + task.restAfterMinutes)
                }
        return busySpans + fixed
    }

    private fun hasOwnReminder(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): Boolean = (occurrence.overrides?.ownReminder ?: task.ownReminder) != null
}
