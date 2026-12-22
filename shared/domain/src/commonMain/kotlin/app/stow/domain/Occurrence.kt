package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.time.Duration

/**
 * The status of one occurrence (*Tasks*: Task status and repetition). [EXPIRED]
 * is a movable occurrence not done when its Done by day ended (AC-18a).
 */
enum class OccurrenceStatus { PLANNED, DONE, SKIPPED, MOVED, CANCELLED, WAITING, MISSED, EXPIRED }

/**
 * One dated occurrence of a task (AC-5). Each has its own status; changing one
 * never changes another occurrence of the same series.
 *
 * [time] is null for open-for-the-day tasks. [moveCount] counts the moves the
 * occurrence has had while staying Planned (owner answer to issue #4).
 * [handPlaced] means the user put it in its slot; [waitingSince] is when it went
 * on the waiting list (AC-17); [notMoved] is the "Not moved" mark (AC-14).
 * [postponedTo] is the last time the reminder was postponed to, null if never;
 * the grace period starts there instead of at [time] (AC-11).
 * [ignoresDoneBy] marks an occurrence the user re-planned by hand after it
 * expired, "only this time" (spec 002 AC-15, #57): it is planned as if its
 * task had no Done by date and never expires again; the task and its other
 * occurrences keep the date.
 * [overrides] are the values the user changed for this one time only (spec
 * 003 AC-48), null when it is the same as its series.
 */
data class Occurrence(
    val taskId: TaskId,
    val date: LocalDate,
    val time: LocalTime?,
    val status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    val moveCount: Int = 0,
    val handPlaced: Boolean = false,
    val waitingSince: LocalDateTime? = null,
    val notMoved: Boolean = false,
    val postponedTo: LocalTime? = null,
    val ignoresDoneBy: Boolean = false,
    val overrides: OccurrenceOverrides? = null,
) {
    init {
        require(moveCount >= 0) { "Move count cannot be negative" }
    }
}

/**
 * The values changed for one time of a task, "only this time" (spec 003
 * AC-48). A null field means "same as the series". The planner uses [energy]
 * and [duration] for that occurrence; [title] and [note] are task text.
 * [ownReminder] is the own reminder's clock time for this time only (spec 004
 * AC-2); it is kept when the occurrence moves.
 */
data class OccurrenceOverrides(
    val title: String? = null,
    val energy: Energy? = null,
    val duration: Duration? = null,
    val note: String? = null,
    val ownReminder: LocalTime? = null,
) {
    init {
        require(title == null || title.isNotBlank()) { "A changed title cannot be blank" }
        require(duration == null || duration.isPositive()) { "A changed duration must be longer than zero" }
    }

    /** True when every field is "same as the series". */
    val isEmpty: Boolean
        get() = title == null && energy == null && duration == null && note == null && ownReminder == null
}

/** True once the occurrence has been moved at least once; shows the moved mark. */
val Occurrence.moved: Boolean get() = moveCount > 0

/**
 * This occurrence moved to [date] at [time]: Planned in the new slot, with one
 * more move counted, no longer waiting or marked "Not moved", and with no
 * postponed reminder left over from the old slot. The original
 * value is unchanged.
 */
fun Occurrence.movedTo(
    date: LocalDate,
    time: LocalTime?,
): Occurrence =
    copy(
        date = date,
        time = time,
        status = OccurrenceStatus.PLANNED,
        moveCount = moveCount + 1,
        waitingSince = null,
        notMoved = false,
        postponedTo = null,
    )
