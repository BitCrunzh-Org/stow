// Named Slots.kt as in plan.md: it holds the slot type and the slot search.
@file:Suppress("MatchingDeclarationName")

package app.stow.planner

import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.SLOT_GRID_MINUTES
import app.stow.domain.Task
import app.stow.domain.TimeMode
import app.stow.domain.TimeRange
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus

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

/**
 * True if [task] fits in [slot] (AC-9): the day stays within both limits with
 * the task added, the slot is not after the task's Done by date and, for a slot
 * with a time, the task's whole duration is inside waking hours and clear of
 * busy time, busy time's rest after, other planned fixed-time tasks and their
 * rest after. Edges may touch. The current time is not looked at here.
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
    val waking = input.waking.on(date.dayOfWeek)
    val inWakingHours = span.start >= waking.start.minuteOfDay && span.end <= waking.end.minuteOfDay
    return inWakingHours && blockedSpans(input, date).none { it.overlaps(span) }
}

/** Busy time and planned fixed-time tasks on [date], each with its rest after. */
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
                val other = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
                Span(start.minuteOfDay, start.minuteOfDay + (other.duration + other.restAfter).inWholeMinutes.toInt())
            }
    return busy + fixed
}

/**
 * The nearest slot where [task] fits (AC-10), from today up to the look-ahead,
 * or null if there is none.
 *
 * A task open for the day gets the nearest day with room (today only while
 * today's waking hours have not ended), with no time. A fixed-time task gets a
 * start on the 30-minute grid, strictly after now: first the nearest one that
 * starts in its preferred time of day, else the nearest one at any time.
 * Preferred time "any" goes straight to the nearest one.
 *
 * With [firstDay] after today, only days from [firstDay] on are searched; the
 * look-ahead still counts from today. The push of the rest of the day uses
 * this to start tomorrow (AC-20).
 */
internal fun findSlot(
    input: PlanInput,
    task: Task,
    firstDay: LocalDate = input.now.date,
): Slot? = nearestSlot(input, task, searchDays(input).filter { it >= firstDay })

/**
 * The slot on [date] alone where [task] fits, by the same rules as [findSlot],
 * or null if there is none. Used when making room on one day (AC-16).
 */
internal fun findSlotOn(
    input: PlanInput,
    task: Task,
    date: LocalDate,
): Slot? = nearestSlot(input, task, listOf(date))

private fun nearestSlot(
    input: PlanInput,
    task: Task,
    days: List<LocalDate>,
): Slot? {
    if (task.timeMode == TimeMode.OPEN_FOR_DAY) {
        return days
            .filter { it != input.now.date || input.now.time < input.waking.on(it.dayOfWeek).end }
            .map { Slot(it, null) }
            .firstOrNull { fits(input, task, it) }
    }
    val preferred = preferredRange(input, task.preferredTime)
    val inPreferred = preferred?.let { range -> nearestOnGrid(input, task, days) { it in range } }
    return inPreferred ?: nearestOnGrid(input, task, days) { true }
}

/** Today and each day after it up to and including the look-ahead. */
private fun searchDays(input: PlanInput): List<LocalDate> =
    (0..input.settings.lookAheadDays).map { input.now.date.plus(it, DateTimeUnit.DAY) }

private fun preferredRange(
    input: PlanInput,
    preferred: PreferredTime,
): TimeRange? {
    val times = input.settings.timesOfDay
    return when (preferred) {
        PreferredTime.MORNING -> times.morning
        PreferredTime.AFTERNOON -> times.afternoon
        PreferredTime.EVENING -> times.evening
        PreferredTime.ANY -> null
    }
}

/** The earliest fitting grid start on the earliest day, among starts that pass [startAllowed]. */
private fun nearestOnGrid(
    input: PlanInput,
    task: Task,
    days: List<LocalDate>,
    startAllowed: (LocalTime) -> Boolean,
): Slot? =
    days.firstNotNullOfOrNull { date ->
        (0 until MINUTES_PER_DAY step SLOT_GRID_MINUTES)
            .map { LocalTime(it / MINUTES_PER_HOUR, it % MINUTES_PER_HOUR) }
            .filter { date != input.now.date || it > input.now.time }
            .filter(startAllowed)
            .map { Slot(date, it) }
            .firstOrNull { fits(input, task, it) }
    }
