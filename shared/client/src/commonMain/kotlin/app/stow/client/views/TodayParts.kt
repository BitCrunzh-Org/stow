// The parts of the Today logic behind TodayModel: row order, the days around today, calendar and load.
@file:Suppress("ktlint:standard:filename")

package app.stow.client.views

import app.stow.api.BusyBlockDto
import app.stow.api.toBusyBlocks
import app.stow.api.toDayLimits
import app.stow.api.toDomain
import app.stow.api.toUserSettings
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.toDomainOrNull
import app.stow.domain.Now
import app.stow.planner.LoadLevel
import app.stow.planner.PlanInput
import app.stow.planner.Planner
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private const val SECONDS_PER_MINUTE = 60
private const val LAST_MINUTE_OF_DAY = 24 * 60 - 1

/** How far Stow plans ahead before there are plan settings (Tasks "Decided questions"). */
private const val DEFAULT_LOOK_AHEAD_DAYS = 14

/** The orders of the Today rows; every one ends in ids, so it is deterministic. */
internal object TodayOrder {
    /** Time order, then occurrence id. */
    val withTime: Comparator<TodayRow> = compareBy<TodayRow>({ it.time }, { it.occurrenceId })

    /** Date, then time (open tasks last), then title, then occurrence id. */
    val byDateTimeTitle: Comparator<TodayRow> =
        compareBy<TodayRow> { it.date }
            .thenBy(nullsLast()) { it.time }
            .thenBy { it.title }
            .thenBy { it.occurrenceId }

    /** Priority (High first), then earlier Done by (none last), then task id, repeat date and occurrence id. */
    fun anyTime(doneByOf: (taskId: String) -> LocalDate?): Comparator<TodayRow> =
        compareByDescending<TodayRow> { it.priority }
            .thenBy(nullsLast()) { doneByOf(it.taskId) }
            .thenBy { it.taskId }
            .thenBy { it.repeatDate }
            .thenBy { it.occurrenceId }
}

/** The days around today (AC-40), and which of today's tasks are over (AC-25a). */
internal object TodayDays {
    fun placeOf(
        day: LocalDate,
        today: LocalDate,
    ): DayPlace =
        when {
            day < today -> DayPlace.EARLIER
            day > today -> DayPlace.LATER
            else -> DayPlace.TODAY
        }

    /** The day before [day], or null when a task that long ago can't be marked late. */
    fun before(
        plan: ShownPlan,
        day: LocalDate,
        today: LocalDate,
    ): LocalDate? {
        val first = today.minus(plan.settings?.lateMarkingDays ?: DEFAULT_LATE_MARKING_DAYS, DateTimeUnit.DAY)
        return day.minus(1, DateTimeUnit.DAY).takeIf { it >= first }
    }

    /** The day after [day], or null when Stow does not plan that far ahead. */
    fun after(
        plan: ShownPlan,
        day: LocalDate,
        today: LocalDate,
    ): LocalDate? {
        val last = today.plus(plan.settings?.lookAheadDays ?: DEFAULT_LOOK_AHEAD_DAYS, DateTimeUnit.DAY)
        return day.plus(1, DateTimeUnit.DAY).takeIf { it <= last }
    }

    /**
     * Whether the time of today's task [row], or the time it is [postponedTo], and its duration have passed at [now].
     * False for a task without a time, and all day for one that runs past midnight.
     */
    fun isOver(
        row: TodayRow,
        postponedTo: LocalTime?,
        now: LocalTime,
    ): Boolean {
        val start = row.time?.let { postponedTo ?: it } ?: return false
        return minuteOf(start) + row.durationMinutes <= minuteOf(now)
    }

    private fun minuteOf(time: LocalTime): Int = time.toSecondOfDay() / SECONDS_PER_MINUTE
}

/** The calendar items of a day (AC-26). */
internal object TodayCalendars {
    /**
     * The calendar of [day] from its Planned [fixed] and [open] rows, or null
     * without plan settings. Busy time is left out while the view settings'
     * Busy time detail is off.
     */
    fun of(
        plan: ShownPlan,
        day: LocalDate,
        fixed: List<TodayRow>,
        open: List<TodayRow>,
    ): TodayCalendar? {
        val settings = plan.settings ?: return null
        val waking = settings.wakingHours[day.dayOfWeek]
        val showBusy = plan.viewSettings?.today?.busyTime ?: true
        val busy = if (showBusy) busyOn(plan, day) else emptyList()
        return waking?.let { TodayCalendar(it.start, it.end, busy, fixed, open) }
    }

    /**
     * The busy blocks on [day]: on one of their weekdays and not paused, in
     * start order; empty without plan settings. Titles are kept, also of
     * private blocks (the user's own phone, AC-41, AC-50).
     */
    fun busyOn(
        plan: ShownPlan,
        day: LocalDate,
    ): List<BusyItem> = busyOn(plan.settings?.busy.orEmpty(), day)

    /** The items of those [blocks] that are on [day], as above. */
    fun busyOn(
        blocks: List<BusyBlockDto>,
        day: LocalDate,
    ): List<BusyItem> =
        blocks
            .filter { block -> day.dayOfWeek in block.days && block.pauses.none { day in it.first..it.last } }
            .map { BusyItem(it.start, it.end, restUntil(it.end, it.restAfterMinutes), it.title) }
            .sortedBy { it.start }

    private fun restUntil(
        end: LocalTime,
        restMinutes: Int,
    ): LocalTime {
        val minutes = (end.toSecondOfDay() / SECONDS_PER_MINUTE + restMinutes).coerceAtMost(LAST_MINUTE_OF_DAY)
        return if (restMinutes <= 0) end else LocalTime.fromSecondOfDay(minutes * SECONDS_PER_MINUTE)
    }
}

/** The day load (AC-27), worked out by `Planner.dayLoad` on the local copy. */
internal object TodayLoad {
    /**
     * The load level of [day], or null without plan settings or with values
     * the domain refuses. Tasks the domain refuses and occurrences whose task
     * is not in the plan are left out.
     */
    fun of(
        plan: ShownPlan,
        now: Now,
        day: LocalDate,
    ): LoadLevel? {
        val settings = plan.settings ?: return null
        val tasks = plan.tasks.mapNotNull { it.toDomainOrNull() }
        val known = tasks.map { it.id.value }.toSet()
        return try {
            val user = settings.toUserSettings()
            val input =
                PlanInput(
                    now = now,
                    tasks = tasks,
                    occurrences = plan.occurrences.filter { it.taskId in known }.map { it.toDomain() },
                    limits = settings.toDayLimits(),
                    waking = user.wakingHours,
                    busy = settings.toBusyBlocks(),
                    settings = user,
                )
            Planner.dayLoad(input, day).level
        } catch (ignored: IllegalArgumentException) {
            null
        }
    }
}
