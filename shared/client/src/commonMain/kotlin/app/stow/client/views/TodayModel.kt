package app.stow.client.views

import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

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
     * days in the Today layout (AC-30). On a day other than today there is no
     * "Earlier, not marked" group and no push button.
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
        val hasLoad = plan.viewSettings?.today?.dayLoad == true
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
        val isToday = day == now.date
        val tasksById = plan.tasks.associateBy { it.id }
        val onDay = plan.occurrences.filter { it.date == day }
        val planned = onDay.filter { it.status == OccurrenceStatus.PLANNED }.mapNotNull { rowOf(it, tasksById) }
        val fixed = planned.filter { it.time != null }.sortedWith(TodayOrder.withTime)
        val open = planned.filter { it.time == null }.sortedWith(TodayOrder.anyTime { tasksById[it]?.doneBy })
        val viewSettings = plan.viewSettings
        val details = ViewPrefs.of(viewSettings).today
        val done = onDay.filter { it.status == OccurrenceStatus.DONE }.mapNotNull { rowOf(it, tasksById) }
        return Today(
            withTime = fixed,
            anyTime = open,
            done = done.sortedWith(TodayOrder.byDateTimeTitle),
            earlierNotMarked = if (isToday) earlierNotMarked(plan, day, tasksById) else emptyList(),
            calendarOn = viewSettings?.calendarOn ?: true,
            calendar = TodayCalendars.of(plan, day, fixed.without(ticked), open.without(ticked)),
            load = null,
            showPush = isToday && planned.any { !it.anchored },
            day = day,
            details = details,
            busy = if (details.busyTime) TodayCalendars.busyOn(plan, day) else emptyList(),
            canUntick = done.map { it.occurrenceId }.filter { plan.canUntick(it, now) }.toSet(),
        )
    }

    private fun List<TodayRow>.without(ticked: Set<String>) = filter { it.occurrenceId !in ticked }

    private fun earlierNotMarked(
        plan: ShownPlan,
        today: LocalDate,
        tasksById: Map<String, TaskDto>,
    ): List<TodayRow> {
        val days = plan.settings?.lateMarkingDays ?: DEFAULT_LATE_MARKING_DAYS
        val window = today.minus(days, DateTimeUnit.DAY)..today.minus(1, DateTimeUnit.DAY)
        return plan.occurrences
            .filter { it.date in window }
            .filter { it.status == OccurrenceStatus.PLANNED || it.status == OccurrenceStatus.MISSED }
            .mapNotNull { rowOf(it, tasksById) }
            .sortedWith(TodayOrder.byDateTimeTitle)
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
