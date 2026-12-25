package app.stow.client.views

import app.stow.api.Action
import app.stow.api.WeekDetailsDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.planner.LoadLevel
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** The number of days the Week view shows, today first (Views "Week view"). */
private const val WEEK_DAYS = 7

/** What a drag or "Flyt til …" moves; a Missed one is a task that was Anchored when its time passed. */
private val MOVED_BY_HAND = setOf(OccurrenceStatus.PLANNED, OccurrenceStatus.MISSED)

/**
 * What the Week view shows (spec 003 AC-30, AC-32, AC-33): [days] from today
 * on, and the counts of the Waiting and Expired lines; a line is hidden when
 * its count is 0. [details] are the Week view's detail switches (AC-35), the
 * *Views* defaults when nothing is synced.
 */
data class Week(
    val days: List<WeekDay>,
    val waitingCount: Int,
    val expiredCount: Int,
    val details: WeekDetailsDto = WeekDetailsDto(),
)

/**
 * One day row of the Week view (AC-30). [taskCount] is the number of Planned
 * occurrences, null while the "Tasks per day" detail is off; [load] is the
 * day load, null while the "Day load" detail is off or without plan
 * settings; [birthdays] are the shown titles of the day's Planned Birthday
 * tasks; [rows] are the day's Planned occurrences, fixed-time ones first in
 * time order, then the rest in the Today "Any time" order; [busy] are the
 * day's busy blocks in start order while the Week "Busy time" detail is on,
 * else empty (the screen shows them without titles).
 */
data class WeekDay(
    val date: LocalDate,
    val dayOfWeek: DayOfWeek,
    val taskCount: Int?,
    val load: LoadLevel?,
    val birthdays: List<String>,
    val rows: List<TodayRow>,
    val busy: List<BusyItem> = emptyList(),
)

/** The result of dragging a task to another day (AC-31). */
sealed class HandMove {
    /** Send [actions] in this order. */
    data class Move(
        val actions: List<Action>,
    ) : HandMove()

    /**
     * The task is Anchored: ask whether to unanchor it first. [title] is the
     * task's shown title; [move] is the move sent after a yes.
     */
    data class AskUnanchor(
        val taskId: String,
        val title: String,
        val move: Action.MoveByHand,
    ) : HandMove() {
        /** Yes sends `Unanchor` and then the move; no leaves the task where it is. */
        fun answer(unanchor: Boolean): List<Action> {
            val unanchorFirst = Action.Unanchor("", taskId)
            return if (unanchor) listOf(unanchorFirst, move) else emptyList()
        }
    }

    /** Nothing to do: same day, neither Planned nor Missed, not in the plan, or a day before today. */
    data object NoMove : HandMove()
}

/**
 * Week logic (plan 003 "views/WeekModel.kt"; spec 003 AC-30, AC-31): pure,
 * no I/O, time passed in. Actions carry `clientActionId = ""`; the queue
 * gives the real id.
 */
object WeekModel {
    /**
     * The Week view of [plan] at [now]: today and the next 6 days. One of the occurrences [ticked], just ticked on
     * their cards, is still at its place while it is Done (AC-39a).
     */
    fun of(
        plan: ShownPlan,
        now: Now,
        ticked: Set<String> = emptySet(),
    ): Week {
        val details = ViewPrefs.of(plan.viewSettings).week
        val tasksById = plan.tasks.associateBy { it.id }
        val days =
            days(now.date).map { date ->
                val today = TodayModel.of(plan, now, null, day = date, ticked = ticked)
                val rows = today.withTime + today.anyTime
                WeekDay(
                    date = date,
                    dayOfWeek = date.dayOfWeek,
                    taskCount = if (details.tasksPerDay) rows.size else null,
                    load = if (details.dayLoad) TodayLoad.of(plan, now, date) else null,
                    birthdays = rows.filter { tasksById[it.taskId]?.type == TaskType.BIRTHDAY }.map { it.title },
                    rows = rows,
                    busy = if (details.busyTime) TodayCalendars.busyOn(plan, date) else emptyList(),
                )
            }
        return Week(days, Lists.waiting(plan).size, Lists.expired(plan, now).size, details)
    }

    /** The days the Week view shows when it is [today]: today and the next 6 days. */
    fun days(today: LocalDate): List<LocalDate> = (0 until WEEK_DAYS).map { today.plus(it, DateTimeUnit.DAY) }

    /**
     * Dragging occurrence [occurrenceId] to [toDate] (AC-31): a move by hand
     * at the occurrence's time (null when open for the day), also over the
     * day's capacity. A Missed one can be moved too, as from "Tidligere". An
     * Anchored task is never moved without the user's yes to unanchoring it
     * first.
     */
    fun drag(
        plan: ShownPlan,
        occurrenceId: String,
        toDate: LocalDate,
        now: Now,
    ): HandMove {
        val occurrence =
            plan.occurrences
                .firstOrNull { it.id == occurrenceId }
                ?.takeIf { it.status in MOVED_BY_HAND && it.date != toDate && toDate >= now.date }
        val task = occurrence?.let { found -> plan.tasks.firstOrNull { it.id == found.taskId } }
        if (occurrence == null || task == null) return HandMove.NoMove
        val move = Action.MoveByHand("", task.id, occurrence.repeatDate, toDate, occurrence.time)
        return if (task.anchored) {
            HandMove.AskUnanchor(task.id, occurrence.overrides?.title ?: task.title, move)
        } else {
            HandMove.Move(listOf(move))
        }
    }
}
