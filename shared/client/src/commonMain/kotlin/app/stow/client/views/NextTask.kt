package app.stow.client.views

import app.stow.api.Action
import app.stow.api.NextDetailsDto
import app.stow.api.OccurrenceDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** The grace period before there are plan settings (Views "Reminders"). */
private const val DEFAULT_GRACE_MINUTES = 30

/** How long before its due time a fixed-time task becomes Next (AC-22 rule 1). */
private const val DUE_SOON_MINUTES = 30

private const val SECONDS_PER_MINUTE = 60

/**
 * What the Next view shows (spec 003 AC-22, AC-23), worked out by [NextTask].
 *
 * - [task]: the task to show; null means "Nothing more today".
 * - [then]: the task that would come next once [task] is done; null while
 *   the "Then:" detail is off or when nothing follows.
 * - [doneCount]: today's Done occurrences; null while the Done count detail
 *   is off.
 * - [details]: the Next view's detail switches (the *Views* defaults when
 *   nothing is synced yet).
 */
data class Next(
    val task: TodayRow?,
    val then: TodayRow?,
    val doneCount: Int?,
    val details: NextDetailsDto,
)

/**
 * "Later today" on a task open for the day (AC-24, OQ-3 a): keeps occurrence
 * [occurrenceId] out of Next on [date] until [until], on this phone only.
 * A plain value; storing it (table `local_snooze`) is not part of this logic.
 */
data class LocalSnooze(
    val occurrenceId: String,
    val date: LocalDate,
    val until: LocalTime,
)

/**
 * Which task is next (plan 003 "views/NextTask.kt"; spec 003 AC-22, AC-23):
 * pure, no I/O, time passed in.
 *
 * The rules, in order, over today's Planned occurrences:
 * 1. A fixed-time task from 30 minutes before its due time (its postponed
 *    time when it has one, else its time) to the end of the grace period
 *    after its due time and duration (plan settings, 30 minutes without
 *    them), whatever is chosen for missed tasks; the earliest due time first.
 * 2. Else the first task open for the day in the Today "Any time" order.
 * 3. Else the next fixed-time task later today, the earliest due time first.
 *
 * A fixed-time task past its grace period and still Planned is not shown.
 * A [LocalSnooze] applies only on its own date and keeps its occurrence out
 * until exactly its `until` time.
 */
object NextTask {
    /**
     * The Next view of [plan] at [now], leaving out occurrences [snoozes]
     * keep out at [now]. "Then:" is what this would pick with the shown task
     * left out as well.
     */
    fun of(
        plan: ShownPlan,
        now: Now,
        snoozes: List<LocalSnooze> = emptyList(),
    ): Next {
        val details = ViewPrefs.of(plan.viewSettings).next
        val planned = TodayModel.plannedOn(plan, now.date)
        val snoozed = snoozes.filter { it.date == now.date && now.time < it.until }.map { it.occurrenceId }.toSet()
        val dueById = plan.occurrences.associateBy({ it.id }, ::dueTime)
        val picker = Picker(now, plan.settings?.gracePeriodMinutes ?: DEFAULT_GRACE_MINUTES, dueById)
        val fixed = planned.fixed.filter { it.occurrenceId !in snoozed }
        val open = planned.open.filter { it.occurrenceId !in snoozed }
        val task = picker.pick(fixed, open)
        val then = task?.takeIf { details.thenLine }?.let { shown -> picker.pick(fixed - shown, open - shown) }
        return Next(
            task = task,
            then = then,
            doneCount = if (details.doneCount) TodayModel.of(plan, now, nowOccurrenceId = null).done.size else null,
            details = details,
        )
    }

    /** Done on the shown [row] (AC-23); the queue fills in the client action id. */
    fun done(row: TodayRow): Action.MarkDone = Action.MarkDone("", row.taskId, row.repeatDate)

    /** Takes the mark as done on [row] back (AC-39a); the queue fills in the client action id. */
    fun undone(row: TodayRow): Action.UnmarkDone = Action.UnmarkDone("", row.taskId, row.repeatDate)

    private fun dueTime(occurrence: OccurrenceDto): LocalTime? = occurrence.postponedTo ?: occurrence.time

    /** The three rules at [now], with due times in minutes of the day. */
    private class Picker(
        now: Now,
        private val graceMinutes: Int,
        private val dueById: Map<String, LocalTime?>,
    ) {
        private val nowMinutes = minutesOf(now.time)

        fun pick(
            fixed: List<TodayRow>,
            open: List<TodayRow>,
        ): TodayRow? {
            val byDue = fixed.mapNotNull { row -> dueOf(row)?.let { row to it } }.sortedBy { it.second }
            val dueNow =
                byDue.firstOrNull { (row, due) ->
                    nowMinutes in due - DUE_SOON_MINUTES..due + row.durationMinutes + graceMinutes
                }
            val later = byDue.firstOrNull { (_, due) -> due - DUE_SOON_MINUTES > nowMinutes }
            return dueNow?.first ?: open.firstOrNull() ?: later?.first
        }

        private fun dueOf(row: TodayRow): Int? = (dueById[row.occurrenceId] ?: row.time)?.let(::minutesOf)

        private fun minutesOf(time: LocalTime): Int = time.toSecondOfDay() / SECONDS_PER_MINUTE
    }
}
