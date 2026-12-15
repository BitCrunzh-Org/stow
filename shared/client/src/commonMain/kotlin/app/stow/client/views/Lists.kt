package app.stow.client.views

import app.stow.api.Action
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus

/** How far back the expired list reaches (Tasks "Expired tasks"). */
private const val EXPIRED_WINDOW_DAYS = 30

/**
 * A task on the waiting list (AC-32). [title] is the one changed for this
 * time if any (AC-48); [time] is the task's set time, null when it is open
 * for the day; [waitingSince] is null when the plan does not know it.
 */
data class WaitingEntry(
    val occurrenceId: String,
    val taskId: String,
    val repeatDate: LocalDate,
    val title: String,
    val waitingSince: LocalDateTime?,
    val time: LocalTime? = null,
)

/** Which kind of reason an expired entry has; what the reason filter uses. */
enum class ExpiredReasonKind { DONE_BY_PASSED, NEAR_NEXT_REPEAT, NEXT_REPEAT_ARRIVED }

/** Why an entry is on the expired list (AC-33). */
sealed class ExpiredReason {
    abstract val kind: ExpiredReasonKind

    /** Its Done by date passed. */
    data object DoneByPassed : ExpiredReason() {
        override val kind = ExpiredReasonKind.DONE_BY_PASSED
    }

    /** Cancelled as the next repeat, on [nextDate], was near. */
    data class NearNextRepeat(
        val nextDate: LocalDate,
    ) : ExpiredReason() {
        override val kind = ExpiredReasonKind.NEAR_NEXT_REPEAT
    }

    /** Cancelled because the next repeat arrived. */
    data object NextRepeatArrived : ExpiredReason() {
        override val kind = ExpiredReasonKind.NEXT_REPEAT_ARRIVED
    }
}

/** An entry on the expired list (AC-33); [date] is the occurrence's date. */
data class ExpiredEntry(
    val occurrenceId: String,
    val taskId: String,
    val repeatDate: LocalDate,
    val title: String,
    val type: TaskType,
    val priority: Priority,
    val reason: ExpiredReason,
    val date: LocalDate,
)

/**
 * The expired list's filter (AC-33): an empty set lets all through, [from]
 * and [to] are inclusive and null means open, and an entry must match every
 * part.
 */
data class ExpiredFilter(
    val types: Set<TaskType> = emptySet(),
    val priorities: Set<Priority> = emptySet(),
    val reasons: Set<ExpiredReasonKind> = emptySet(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
) {
    /** Whether [entry] passes the filter. */
    fun matches(entry: ExpiredEntry): Boolean =
        (types.isEmpty() || entry.type in types) &&
            (priorities.isEmpty() || entry.priority in priorities) &&
            (reasons.isEmpty() || entry.reason.kind in reasons) &&
            (from == null || entry.date >= from) &&
            (to == null || entry.date <= to)
}

/**
 * The waiting and expired lists (plan 003 "views/Lists.kt"; spec 003 AC-32,
 * AC-33): pure, no I/O, time passed in. Actions carry `clientActionId = ""`.
 */
object Lists {
    private val longestWaitingFirst: Comparator<WaitingEntry> =
        compareBy<WaitingEntry, LocalDateTime?>(nullsLast()) { it.waitingSince }.thenBy { it.occurrenceId }

    /** Every Waiting occurrence whose task is in the plan, the longest waiting first. */
    fun waiting(plan: ShownPlan): List<WaitingEntry> {
        val tasksById = plan.tasks.associateBy { it.id }
        return plan.occurrences
            .filter { it.status == OccurrenceStatus.WAITING }
            .mapNotNull { occurrence ->
                tasksById[occurrence.taskId]?.let { task ->
                    WaitingEntry(
                        occurrenceId = occurrence.id,
                        taskId = task.id,
                        repeatDate = occurrence.repeatDate,
                        title = shownTitle(occurrence, task),
                        waitingSince = occurrence.waitingSince,
                        time = task.time.takeIf { task.timeMode == TimeMode.FIXED_TIME },
                    )
                }
            }.sortedWith(longestWaitingFirst)
    }

    /** Places a waiting task on [date] by hand, at its set time if it has one. */
    fun place(
        entry: WaitingEntry,
        date: LocalDate,
    ): Action.MoveByHand = Action.MoveByHand("", entry.taskId, entry.repeatDate, date, entry.time)

    /** Lets a waiting task go by skipping it. */
    fun letGo(entry: WaitingEntry): Action.MarkSkipped = Action.MarkSkipped("", entry.taskId, entry.repeatDate)

    /**
     * The Expired and Cancelled occurrences dated today minus 30 days or later
     * that pass [filter], the newest date first. Older ones drop off the list
     * and keep their status.
     */
    fun expired(
        plan: ShownPlan,
        now: Now,
        filter: ExpiredFilter = ExpiredFilter(),
    ): List<ExpiredEntry> {
        val oldest = now.date.minus(EXPIRED_WINDOW_DAYS, DateTimeUnit.DAY)
        val tasksById = plan.tasks.associateBy { it.id }
        return plan.occurrences
            .filter { it.status == OccurrenceStatus.EXPIRED || it.status == OccurrenceStatus.CANCELLED }
            .filter { it.date >= oldest }
            .mapNotNull { occurrence ->
                tasksById[occurrence.taskId]?.let { task ->
                    ExpiredEntry(
                        occurrenceId = occurrence.id,
                        taskId = task.id,
                        repeatDate = occurrence.repeatDate,
                        title = shownTitle(occurrence, task),
                        type = task.type,
                        priority = task.priority,
                        reason = reasonOf(occurrence, plan),
                        date = occurrence.date,
                    )
                }
            }.filter(filter::matches)
            .sortedWith(compareByDescending<ExpiredEntry> { it.date }.thenBy { it.occurrenceId })
    }

    /** Re-plans an expired task by hand; there is no "Let it go" here (OQ-5 c). */
    fun replan(entry: ExpiredEntry): Action.ReplanExpired = Action.ReplanExpired("", entry.taskId, entry.repeatDate)

    /**
     * Expired means its Done by passed. A Cancelled one takes its reason from
     * the task's latest move to Cancelled; without one it counts as cancelled
     * because the next repeat arrived.
     */
    private fun reasonOf(
        occurrence: OccurrenceDto,
        plan: ShownPlan,
    ): ExpiredReason {
        if (occurrence.status == OccurrenceStatus.EXPIRED) return ExpiredReason.DoneByPassed
        val cancel =
            plan.moves
                .filter { it.taskId == occurrence.taskId && it.to == MoveTargetDto.Cancelled }
                .maxWithOrNull(MoveOrder.oldestFirst)
        return when (val reason = cancel?.reason) {
            is MoveReasonDto.NearNextRepeat -> ExpiredReason.NearNextRepeat(reason.nextDate)
            else -> ExpiredReason.NextRepeatArrived
        }
    }

    private fun shownTitle(
        occurrence: OccurrenceDto,
        task: TaskDto,
    ): String = occurrence.overrides?.title ?: task.title
}
