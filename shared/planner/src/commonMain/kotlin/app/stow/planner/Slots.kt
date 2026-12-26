// Named Slots.kt as in plan.md: it holds the slot type and the slot search.
@file:Suppress("MatchingDeclarationName")

package app.stow.planner

import app.stow.domain.OccurrenceStatus
import app.stow.domain.SLOT_GRID_MINUTES
import app.stow.domain.Task
import app.stow.domain.TimeMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.math.abs

/** A place on the calendar: a [date] and a start [time], or no time for a task open for the day. */
data class Slot(
    val date: LocalDate,
    val time: LocalTime?,
) : MoveTarget

private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR

/** A span of minutes of the day: [start] included, [end] excluded. May end past midnight. */
private data class Span(
    val start: Int,
    val end: Int,
) {
    fun overlaps(other: Span): Boolean = start < other.end && other.start < end
}

private val LocalTime.minuteOfDay: Int get() = hour * MINUTES_PER_HOUR + minute

/** Every start time on the 30-minute grid, from 00:00. */
private val gridTimes: List<LocalTime> =
    (0 until MINUTES_PER_DAY step SLOT_GRID_MINUTES).map { LocalTime(it / MINUTES_PER_HOUR, it % MINUTES_PER_HOUR) }

/**
 * True if [task] fits in [slot] (AC-9): the day stays within both limits with
 * the task added, the slot is not after the task's Done by date and, for a slot
 * with a time, the task's whole duration is inside waking hours and, with its
 * own rest after (owner answer to #19), clear of busy time, busy time's rest
 * after, other planned fixed-time tasks and their rest after. Edges may touch. The current time is not looked at here.
 */
internal fun fits(
    input: PlanInput,
    task: Task,
    slot: Slot,
): Boolean {
    val time = slot.time
    return hasRoom(input, task, slot.date) &&
        task.doneBy.let { it == null || slot.date <= it } &&
        (time == null || isTimeFree(input, task, slot.date, time))
}

private fun hasRoom(
    input: PlanInput,
    task: Task,
    date: LocalDate,
): Boolean {
    val load = dayLoad(input, date)
    val limit = input.limits.on(date.dayOfWeek)
    return load.energy + task.energy.value <= limit.energy && load.count + 1 <= limit.tasks
}

private fun isTimeFree(
    input: PlanInput,
    task: Task,
    date: LocalDate,
    time: LocalTime,
): Boolean {
    val span = Span(time.minuteOfDay, time.minuteOfDay + task.duration.inWholeMinutes.toInt())
    val withRest = span.copy(end = span.end + task.restAfter.inWholeMinutes.toInt())
    val waking = input.waking.on(date.dayOfWeek)
    val inWakingHours = span.start >= waking.start.minuteOfDay && span.end <= waking.end.minuteOfDay
    return inWakingHours && blockedSpans(input, date).none { it.overlaps(withRest) }
}

/**
 * Busy time and planned fixed-time tasks on [date], each with its rest after;
 * a task with the duration changed for that one time (spec 003 AC-48).
 */
private fun blockedSpans(
    input: PlanInput,
    date: LocalDate,
): List<Span> {
    val busy =
        input.busy
            .filter { it.isOn(date) }
            .map { Span(it.start.minuteOfDay, it.end.minuteOfDay + it.restAfter.inWholeMinutes.toInt()) }
    val tasksById = input.tasks.associateBy { it.id }
    val fixed =
        input.occurrences
            .filter { it.date == date && it.status == OccurrenceStatus.PLANNED }
            .mapNotNull { occurrence ->
                val start = occurrence.time ?: return@mapNotNull null
                val task = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
                val other = task.forOccurrence(occurrence)
                Span(start.minuteOfDay, start.minuteOfDay + (other.duration + other.restAfter).inWholeMinutes.toInt())
            }
    return busy + fixed
}

/**
 * The nearest slot where [task] fits (AC-10), from today up to the look-ahead,
 * or null if there is none.
 *
 * A task open for the day, or set to fixed time with no time (owner answer to
 * #11), gets the nearest day with room (today only while today's waking hours
 * have not ended), with no time. A fixed-time task gets a
 * start on the 30-minute grid, strictly after now: first the nearest one that
 * starts in its preferred time of day, else the nearest one at any time.
 * Preferred time "any" goes straight to the nearest one.
 *
 * With [firstDay] after today, only days from [firstDay] on are searched; the
 * look-ahead still counts from today. The push of the rest of the day uses
 * this to start tomorrow (AC-20).
 *
 * [missed] is given only when the occurrence is re-planned because its fixed
 * time passed: its old date and time. Then the search follows [afterMissed]
 * and never uses a later slot on that date (#39); [findSlotLaterToday] does.
 * With [lastDay], no day after it is searched (AC-19, see [RepeatLimit]).
 */
internal fun findSlot(
    input: PlanInput,
    task: Task,
    firstDay: LocalDate = input.now.date,
    missed: Slot? = null,
    lastDay: LocalDate? = null,
): Slot? {
    val days = searchDays(input).filter { it >= firstDay && (lastDay == null || it <= lastDay) }
    val missedTime = missed?.time
    return if (missedTime == null || task.time == null) {
        nearestSlot(input, task, days)
    } else {
        afterMissed(input, task, days, missed.date, missedTime)
    }
}

/**
 * The slot on [date] alone where [task] fits, by the same rules as [findSlot],
 * or null if there is none. Used when making room on one day (AC-16).
 */
internal fun findSlotOn(
    input: PlanInput,
    task: Task,
    date: LocalDate,
): Slot? = nearestSlot(input, task, listOf(date))

/** The nearest slot on [days] where [task] fits, by the rules of [findSlot] for one that was not missed. */
internal fun nearestSlot(
    input: PlanInput,
    task: Task,
    days: List<LocalDate>,
): Slot? {
    if (task.timeMode == TimeMode.OPEN_FOR_DAY || task.time == null) {
        return days
            .filter { it != input.now.date || input.now.time < input.waking.on(it.dayOfWeek).end }
            .map { Slot(it, null) }
            .firstOrNull { fits(input, task, it) }
    }
    val preferred = input.settings.timesOfDay.rangeOf(task.preferredTime)
    val inPreferred = preferred?.let { range -> nearestOnGrid(input, task, days) { _, time -> time in range } }
    return inPreferred ?: nearestOnGrid(input, task, days) { _, _ -> true }
}

/**
 * The slot for a fixed-time occurrence missed on [missedDate] at [missedTime]
 * on a later day (AC-10, owner answers to #12, #17, #18 and #39). Its time of
 * day is the one [missedTime] falls in or is nearest to. It is never placed later on
 * [missedDate], at any time; on the nearest later day where it fits in that
 * time of day it keeps [missedTime] if that fits, else it takes the fitting grid
 * time in that time of day nearest to [missedTime] (the earlier one on a tie).
 * If no later day has room in that time of day, it takes the nearest grid slot
 * at any time on a day after [missedDate].
 */
private fun afterMissed(
    input: PlanInput,
    task: Task,
    days: List<LocalDate>,
    missedDate: LocalDate,
    missedTime: LocalTime,
): Slot? {
    val times = input.settings.timesOfDay
    val range = times.rangeOf(times.nearest(missedTime)) ?: return nearestSlot(input, task, days)
    val candidates =
        listOf(missedTime) +
            gridTimes.filter { it in range }.sortedBy { abs(it.minuteOfDay - missedTime.minuteOfDay) }
    val later =
        days.filter { it > missedDate }.firstNotNullOfOrNull { date ->
            candidates
                .filter { date != input.now.date || it > input.now.time }
                .map { Slot(date, it) }
                .firstOrNull { fits(input, task, it) }
        }
    return later ?: nearestOnGrid(input, task, days.filter { it > missedDate }) { _, _ -> true }
}

/** Today and each day after it up to and including the look-ahead. */
private fun searchDays(input: PlanInput): List<LocalDate> =
    (0..input.settings.lookAheadDays).map { input.now.date.plus(it, DateTimeUnit.DAY) }

/** The earliest fitting grid start on the earliest day, among starts that pass [startAllowed]. */
internal fun nearestOnGrid(
    input: PlanInput,
    task: Task,
    days: List<LocalDate>,
    startAllowed: (LocalDate, LocalTime) -> Boolean,
): Slot? =
    days.firstNotNullOfOrNull { date ->
        gridTimes
            .filter { date != input.now.date || it > input.now.time }
            .filter { startAllowed(date, it) }
            .map { Slot(date, it) }
            .firstOrNull { fits(input, task, it) }
    }
