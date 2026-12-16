package app.stow.ui.week

import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.store.ServerCopy
import app.stow.domain.OccurrenceStatus
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.occurrenceOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus

/**
 * Plans for the Week view tests (T-23), on top of the Next view fixtures: today is Tuesday 15 December 2026,
 * default plan settings in Europe/Copenhagen, 6 energy points and 5 tasks a day. The week shown is
 * Tuesday 15 to Monday 21 December. Occurrence ids are `occ-<name>`, task ids `task-<name>`.
 */
object WeekUiFixtures {
    val WEDNESDAY: LocalDate = day(1)
    val THURSDAY: LocalDate = day(2)
    val FRIDAY: LocalDate = day(3)

    /** Today plus [days]. */
    fun day(days: Int): LocalDate = TODAY.plus(days, DateTimeUnit.DAY)

    /** A Planned occurrence of [task] on [date] (also its repeat date). */
    fun on(
        task: TaskDto,
        date: LocalDate,
    ): OccurrenceDto = occurrenceOf(task).copy(repeatDate = date, date = date)

    /** A Waiting occurrence of [task] (repeat date today) that has waited since [since]. */
    fun waiting(
        task: TaskDto,
        since: LocalDateTime,
    ): OccurrenceDto = occurrenceOf(task, OccurrenceStatus.WAITING).copy(waitingSince = since)

    /** The server copy with default plan and view settings, holding [tasks] and [occurrences]. */
    fun copyWith(
        tasks: List<TaskDto>,
        occurrences: List<OccurrenceDto>,
    ): ServerCopy = copyOf().copy(tasks = tasks, occurrences = occurrences)
}
