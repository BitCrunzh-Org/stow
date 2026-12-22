package app.stow.client.views

import app.stow.api.TodayDetailsDto
import app.stow.domain.Priority
import app.stow.planner.LoadLevel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * What the Today view shows for one day (spec 003 AC-25 … AC-28, AC-40),
 * worked out by [TodayModel].
 *
 * - [now]: the occurrence the Next view shows, when it is Planned on the day;
 *   it is in neither [atSetTimes] nor [anyTime].
 * - [atSetTimes]: Planned fixed-time occurrences, in time order.
 * - [anyTime]: Planned open-for-the-day occurrences, by priority (High
 *   first), then earlier Done by, then task id and repeat date.
 * - [done]: occurrences done on the day; its size is the count in "Done (n)".
 *   Skipped occurrences are in no group.
 * - [earlierNotMarked]: Missed or still Planned occurrences (Not moved ones
 *   included) from the late-marking limit back up to yesterday, by date, then
 *   time, then title; empty when the group is hidden.
 * - [calendarOn]: the view settings' calendar switch, on when there are none.
 * - [calendar]: the calendar items, null without plan settings.
 * - [load]: the day load from `Planner.dayLoad`, null while the Day load
 *   detail is off or without plan settings.
 * - [showPush]: whether "Push the rest of today" shows.
 * - [day]: the day shown, so a tapped calendar slot adds on that day.
 * - [details]: the Today view's detail switches (AC-35), the *Views*
 *   defaults when nothing is synced.
 * - [busy]: the day's busy blocks in start order while the Busy time detail
 *   is on (AC-35), for the list layout; empty while it is off or without
 *   plan settings. They are no task rows and are in none of the groups.
 */
data class Today(
    val now: TodayRow?,
    val atSetTimes: List<TodayRow>,
    val anyTime: List<TodayRow>,
    val done: List<TodayRow>,
    val earlierNotMarked: List<TodayRow>,
    val calendarOn: Boolean,
    val calendar: TodayCalendar?,
    val load: LoadLevel?,
    val showPush: Boolean,
    val day: LocalDate,
    val details: TodayDetailsDto = TodayDetailsDto(),
    val busy: List<BusyItem> = emptyList(),
)

/**
 * One occurrence as a row. [title], [energy], [durationMinutes] and [note]
 * are the values changed for this one time where there are any (AC-48), else
 * the task's. [taskId] and [repeatDate] are what `MarkDone` and
 * `MarkSkipped` need; [time] is null for an open-for-the-day task.
 */
data class TodayRow(
    val occurrenceId: String,
    val taskId: String,
    val repeatDate: LocalDate,
    val date: LocalDate,
    val time: LocalTime?,
    val title: String,
    val energy: Int,
    val durationMinutes: Int,
    val note: String?,
    val priority: Priority,
    val anchored: Boolean,
)

/**
 * The calendar for one day (AC-26): the day's waking hours from
 * [wakingStart] to [wakingEnd], its [busy] time in start order, the Planned
 * fixed-time occurrences ([fixed], the Now one too, in time order) and the
 * Planned open-for-the-day occurrences ([openStrip], the Now one too, in the
 * Any time order). Done occurrences are not on the calendar.
 */
data class TodayCalendar(
    val wakingStart: LocalTime,
    val wakingEnd: LocalTime,
    val busy: List<BusyItem>,
    val fixed: List<TodayRow>,
    val openStrip: List<TodayRow>,
)

/**
 * A busy block on the calendar from [start] to [end], its rest after it
 * shaded up to [restUntil] (equal to [end] without rest, at most 23:59).
 * [title] is null for a block without one; the user's own phone shows the
 * title also of a private block (AC-41, AC-50).
 */
data class BusyItem(
    val start: LocalTime,
    val end: LocalTime,
    val restUntil: LocalTime,
    val title: String?,
)
