package app.stow.client.helper

import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.views.ExpiredReason
import app.stow.domain.Now
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** Where a task is, which time of it that is, and what is changed and [ticked] for that one time. */
private class Placed(
    val place: HelperTaskPlace,
    val repeatDate: LocalDate?,
    val changed: OccurrenceOverridesDto? = null,
    val ticked: List<String> = emptyList(),
)

/**
 * The Tasks area's logic (slice 005 AC-27): pure, from the helper's plan alone. `now` is the user's local date and
 * time.
 */
object HelperTasksView {
    /** The lists of [plan], each with only the tasks that pass [filter]. */
    fun lists(
        plan: HelperPlan,
        now: Now,
        filter: HelperTaskFilter = HelperTaskFilter(),
    ): HelperTaskLists {
        val shown = plan.tasks.filter(filter::matches)
        val tasksById = shown.associateBy { it.id }
        val (repeating, single) = Listing(plan, now).of(shown).partition { it.task.repeat != RepeatRuleDto.None }
        return HelperTaskLists(
            repeating = repeating,
            single = single,
            waiting =
                plan.waiting
                    ?.mapNotNull { waiting -> tasksById[waiting.taskId]?.let { waitingTask(it, waiting) } }
                    ?.sortedWith(longestWaitingFirst),
            expired =
                plan.expired
                    .mapNotNull { expired -> tasksById[expired.taskId]?.let { expiredTask(it, expired) } }
                    .sortedWith(compareByDescending<HelperExpiredTask> { it.date }.thenBy { it.task.id }),
            proposals = plan.proposals.filter { filter.matches(it.task) },
        )
    }

    /**
     * Task [taskId] opened at its occurrence for [repeatDate], wherever that is now, or the task itself when
     * [repeatDate] is null. Null when it is no longer in the plan.
     */
    fun opened(
        plan: HelperPlan,
        taskId: String,
        repeatDate: LocalDate?,
        now: Now,
    ): HelperOpenedTask? {
        val task = plan.tasks.firstOrNull { it.id == taskId } ?: return null
        val rows = HelperRows(plan, now)
        val listed = if (repeatDate == null) Listing(plan, now).of(listOf(task)).firstOrNull() else null
        val placed =
            inPlan(plan, rows, taskId, listed?.next?.repeatDate ?: repeatDate)
                ?: waiting(plan, taskId, repeatDate)
                // The series itself, not one time of it that is over.
                ?: listed?.let { Placed(HelperTaskPlace.Later(it.day), repeatDate = null) }
                ?: expired(plan, taskId, repeatDate)
        return placed?.let {
            val changed = it.changed
            HelperOpenedTask(
                task = task,
                repeatDate = it.repeatDate,
                place = it.place,
                title = changed?.title ?: task.title,
                energy = changed?.energy ?: task.energy,
                durationMinutes = changed?.durationMinutes ?: task.durationMinutes,
                note = changed?.note ?: task.note,
                history = rows.history(taskId),
                subtasksDone = task.ownAmong(it.ticked),
            )
        }
    }

    private fun inPlan(
        plan: HelperPlan,
        rows: HelperRows,
        taskId: String,
        repeatDate: LocalDate?,
    ): Placed? {
        val occurrence = plan.occurrences.firstOrNull { it.taskId == taskId && it.repeatDate == repeatDate }
        val row = occurrence?.let(rows::of) ?: return null
        return Placed(HelperTaskPlace.InPlan(row), row.repeatDate, occurrence.overrides, occurrence.subtasksDone)
    }

    /** Any that waits when [repeatDate] is null; so too in [expired]. */
    private fun waiting(
        plan: HelperPlan,
        taskId: String,
        repeatDate: LocalDate?,
    ): Placed? =
        plan.waiting
            ?.firstOrNull { it.taskId == taskId && (repeatDate == null || it.repeatDate == repeatDate) }
            ?.let { Placed(HelperTaskPlace.Waiting(it.waitingSince), it.repeatDate, it.overrides, it.subtasksDone) }

    private fun expired(
        plan: HelperPlan,
        taskId: String,
        repeatDate: LocalDate?,
    ): Placed? =
        plan.expired
            .firstOrNull { it.taskId == taskId && (repeatDate == null || it.repeatDate == repeatDate) }
            ?.let {
                val place = HelperTaskPlace.Expired(it.date, reasonOf(it.reason))
                Placed(place, it.repeatDate, it.overrides, it.subtasksDone)
            }

    private fun waitingTask(
        task: HelperTaskDto,
        waiting: HelperWaitingDto,
    ) = HelperWaitingTask(task, waiting.repeatDate, waiting.overrides?.title ?: task.title, waiting.waitingSince)

    private fun expiredTask(
        task: HelperTaskDto,
        expired: HelperExpiredDto,
    ) = HelperExpiredTask(
        task = task,
        repeatDate = expired.repeatDate,
        title = expired.overrides?.title ?: task.title,
        date = expired.date,
        reason = reasonOf(expired.reason),
    )

    private fun reasonOf(reason: HelperMoveReasonDto): ExpiredReason {
        val nextDate = reason.nextDate
        return when {
            reason.kind == HelperMoveReasonKind.DONE_BY_PASSED -> ExpiredReason.DoneByPassed
            nextDate != null -> ExpiredReason.NearNextRepeat(nextDate)
            else -> ExpiredReason.NextRepeatArrived
        }
    }

    private val longestWaitingFirst: Comparator<HelperWaitingTask> =
        compareBy<HelperWaitingTask, LocalDateTime?>(nullsLast()) { it.waitingSince }.thenBy { it.task.id }
}

/** The time of the day the task is at: that of [HelperListedTask.next], or its own when its day is later. */
fun HelperListedTask.timeOfDay(): LocalTime? =
    if (next != null) next.time else task.time.takeIf { day != null && task.timeMode == TimeMode.FIXED_TIME }

internal val TO_BE_DONE = setOf(HelperTaskStatus.PLANNED, HelperTaskStatus.NOT_MARKED)

/** Finds the next time of each task of [plan] at [now]. */
private class Listing(
    private val plan: HelperPlan,
    private val now: Now,
) {
    private val rows = HelperRows(plan, now)
    private val occurrences = plan.occurrences.filter { it.date >= now.date }.groupBy { it.taskId }
    private val waiting = plan.waiting.orEmpty().associateBy { it.taskId }
    private val expired = plan.expired.map { it.taskId }.toSet()
    private val lastDay = plan.days.lastOrNull()?.date

    /** [tasks] in the order of their next day, without the single ones that are over. */
    fun of(tasks: List<HelperTaskDto>): List<HelperListedTask> =
        tasks.mapNotNull(::listed).sortedWith(
            compareBy<HelperListedTask, LocalDate?>(nullsLast()) { it.day }
                .thenBy(nullsLast()) { it.timeOfDay() }
                .thenBy { it.title }
                .thenBy { it.task.id },
        )

    private fun listed(task: HelperTaskDto): HelperListedTask? {
        val repeats = task.repeat != RepeatRuleDto.None
        return if (repeats) series(task) else single(task)
    }

    /** A series keeps its own title and energy, whatever is changed for one time. */
    private fun series(task: HelperTaskDto): HelperListedTask {
        val next = rowsOf(task).firstOrNull { it.status in TO_BE_DONE }
        val waits = next == null && task.id in waiting
        val day = next?.date ?: task.date.takeIf { !waits && isLater(it) }
        return HelperListedTask(task, task.title, task.energy, next, day, waits)
    }

    /** Null when it is over. Without the permission nothing tells one that waits from that (AC-20). */
    private fun single(task: HelperTaskDto): HelperListedTask? {
        val next = rowsOf(task).firstOrNull()
        val waits = waiting[task.id]
        return when {
            next != null -> {
                HelperListedTask(task, next.title, next.energy, next, next.date, waits = false)
            }

            waits != null -> {
                val changed = waits.overrides
                val title = changed?.title ?: task.title
                HelperListedTask(task, title, changed?.energy ?: task.energy, next = null, day = null, waits = true)
            }

            isLater(task.date) && task.id !in expired -> {
                HelperListedTask(task, task.title, task.energy, next = null, day = task.date, waits = false)
            }

            else -> {
                null
            }
        }
    }

    /** The occurrences of [task] from today on, in time order. */
    private fun rowsOf(task: HelperTaskDto): List<HelperTaskRow> =
        occurrences[task.id]
            .orEmpty()
            .mapNotNull(rows::of)
            .sortedWith(compareBy<HelperTaskRow> { it.date }.thenBy(nullsLast()) { it.time })

    /** Whether [day] is after the look-ahead limit; before the user has plan settings, whether it is not past. */
    private fun isLater(day: LocalDate): Boolean = if (lastDay == null) day >= now.date else day > lastDay
}
