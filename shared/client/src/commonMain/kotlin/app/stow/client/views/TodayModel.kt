package app.stow.client.views

import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate

/** The statuses of a task on its day that the user has not marked. */
private val NOT_MARKED = setOf(OccurrenceStatus.PLANNED, OccurrenceStatus.MISSED)

/** A day's Planned occurrences: [fixed] with a time, in time order, and [open] without, in the Any time order. */
internal data class PlannedRows(
    val fixed: List<TodayRow>,
    val open: List<TodayRow>,
)

/**
 * Today logic (plan 003 "views/TodayModel.kt"; spec 003 AC-25 … AC-28
 * visibility, AC-40): pure, no I/O, time passed in. See [Today] for the
 * groups and their order.
 */
object TodayModel {
    /**
     * Today's view of [plan] at [now] (the local date and time in the plan's
     * zone). [nowOccurrenceId] is the occurrence the Next view shows (AC-22),
     * or null. Since AC-25 was changed on 2026-12-22 it no longer has a group
     * of its own: it stays in [Today.withTime] or [Today.anyTime] like any
     * other row, so it does not change the result. The parameter is kept so
     * callers keep passing what Next shows.
     *
     * [day] is the day to show, today by default; the Week view opens other
     * days in the Today layout (AC-30), and the arrows lead to them (AC-40).
     * On a day other than today there is no push button.
     *
     * [ticked] are the occurrences just ticked on their cards (AC-39a): until
     * their time is over one that is Done has the place it had before its
     * mark, and is not in [Today.done]. The calendar and the load follow
     * [plan] at once.
     */
    @Suppress("UnusedParameter", "UNUSED_PARAMETER")
    fun of(
        plan: ShownPlan,
        now: Now,
        nowOccurrenceId: String?,
        day: LocalDate = now.date,
        ticked: Set<String> = emptySet(),
    ): Today {
        val hasLoad = plan.viewSettings?.today?.dayLoad == true && day >= now.date
        return rowsOf(plan.beforeTicks(ticked), now, day, ticked)
            .copy(load = if (hasLoad) TodayLoad.of(plan, now, day) else null)
    }

    /** All of [Today] but its load. */
    private fun rowsOf(
        plan: ShownPlan,
        now: Now,
        day: LocalDate,
        ticked: Set<String>,
    ): Today {
        val place = TodayDays.placeOf(day, now.date)
        val isEarlier = place == DayPlace.EARLIER
        val planned = if (isEarlier) PlannedRows(emptyList(), emptyList()) else plannedOn(plan, day)
        val notMarked = notMarked(plan, now, day)
        val over = notMarked.map { it.occurrenceId }.toSet()
        val viewSettings = plan.viewSettings
        val details = ViewPrefs.of(viewSettings).today
        val done = rowsOn(plan, day) { it.status == OccurrenceStatus.DONE }
        val calendar = TodayCalendars.of(plan, day, planned.fixed.without(ticked), planned.open.without(ticked))
        return Today(
            withTime = planned.fixed.without(over),
            anyTime = planned.open,
            done = done.sortedWith(TodayOrder.byDateTimeTitle),
            earlierNotMarked = notMarked,
            calendarOn = viewSettings?.calendarOn ?: true,
            calendar = calendar.takeUnless { isEarlier },
            load = null,
            showPush = place == DayPlace.TODAY && (planned.fixed + planned.open).any { !it.anchored },
            day = day,
            details = details,
            busy = if (details.busyTime && !isEarlier) TodayCalendars.busyOn(plan, day) else emptyList(),
            canUntick = done.map { it.occurrenceId }.filter { plan.canUntick(it, now) }.toSet(),
            dayBefore = TodayDays.before(plan, day, now.date),
            dayAfter = TodayDays.after(plan, day, now.date),
            place = place,
        )
    }

    private fun List<TodayRow>.without(ids: Set<String>) = filter { it.occurrenceId !in ids }

    /** The Planned occurrences on [day], also those whose time is over, for the views that do not set them apart. */
    internal fun plannedOn(
        plan: ShownPlan,
        day: LocalDate,
    ): PlannedRows {
        val doneBy = plan.tasks.associate { it.id to it.doneBy }
        val (fixed, open) = rowsOn(plan, day) { it.status == OccurrenceStatus.PLANNED }.partition { it.time != null }
        return PlannedRows(fixed.sortedWith(TodayOrder.withTime), open.sortedWith(TodayOrder.anyTime { doneBy[it] }))
    }

    /** [Today.earlierNotMarked] of [day]. */
    private fun notMarked(
        plan: ShownPlan,
        now: Now,
        day: LocalDate,
    ): List<TodayRow> {
        if (day > now.date) return emptyList()
        val postponed = plan.occurrences.associate { it.id to it.postponedTo }
        return rowsOn(plan, day) { it.status in NOT_MARKED }
            .filter { day < now.date || TodayDays.isOver(it, postponed[it.occurrenceId], now.time) }
            .sortedWith(TodayOrder.byDateTimeTitle)
    }

    private fun rowsOn(
        plan: ShownPlan,
        day: LocalDate,
        isShown: (OccurrenceDto) -> Boolean,
    ): List<TodayRow> {
        val tasksById = plan.tasks.associateBy { it.id }
        return plan.occurrences.filter { it.date == day && isShown(it) }.mapNotNull { rowOf(it, tasksById) }
    }

    /**
     * The row of the occurrence [occurrenceId] on any day of [plan], as Today would show it, or null when it or
     * its task is not in the plan (a tapped reminder opens its task sheet from this; spec 004 AC-15).
     */
    fun row(
        plan: ShownPlan,
        occurrenceId: String,
    ): TodayRow? {
        val occurrence = plan.occurrences.firstOrNull { it.id == occurrenceId } ?: return null
        return rowOf(occurrence, plan.tasks.associateBy { it.id })
    }

    /** The row of [occurrence] with its changed values (AC-48), or null when its task is not in the plan. */
    private fun rowOf(
        occurrence: OccurrenceDto,
        tasksById: Map<String, TaskDto>,
    ): TodayRow? {
        val task = tasksById[occurrence.taskId] ?: return null
        val changed = occurrence.overrides
        return TodayRow(
            occurrenceId = occurrence.id,
            taskId = task.id,
            repeatDate = occurrence.repeatDate,
            date = occurrence.date,
            time = occurrence.time,
            title = changed?.title ?: task.title,
            energy = changed?.energy ?: task.energy,
            durationMinutes = changed?.durationMinutes ?: task.durationMinutes,
            note = changed?.note ?: task.note,
            priority = task.priority,
            anchored = task.anchored,
            type = task.type,
            pictogram = task.pictogram,
        )
    }
}
