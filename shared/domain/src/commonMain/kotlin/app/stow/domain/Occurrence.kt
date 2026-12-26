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
 * it counts as the time instead of [time] for when the occurrence has passed (AC-11).
 * [ignoresDoneBy] marks an occurrence the user re-planned by hand after it
 * expired, "only this time" (spec 002 AC-15, #57): it is planned as if its
 * task had no Done by date and never expires again; the task and its other
 * occurrences keep the date.
 * [overrides] are the values the user changed for this one time only (spec
 * 003 AC-48), null when it is the same as its series.
 * [beforeDone] is what a Done occurrence goes back to when its mark is taken
 * back (spec 003 AC-39a); null when it is not Done, and for a mark from before
 * this was remembered. [takenBackAt] is when a mark as done was last taken
 * back; the grace period starts again there.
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
    val beforeDone: BeforeDone? = null,
    val takenBackAt: LocalDateTime? = null,
) {
    init {
        require(moveCount >= 0) { "Move count cannot be negative" }
    }
}

/** What marking an occurrence Done changes: its [status] and [waitingSince] from before the mark (spec 003 AC-39a). */
data class BeforeDone(
    val status: OccurrenceStatus,
    val waitingSince: LocalDateTime? = null,
)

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

/** This occurrence marked Done, remembering what it was so the mark can be taken back (spec 003 AC-39a). */
fun Occurrence.markedDone(): Occurrence =
    copy(
        status = OccurrenceStatus.DONE,
        waitingSince = null,
        beforeDone = BeforeDone(status, waitingSince),
    )

/**
 * This Done occurrence with its mark taken back at [now] (spec 003 AC-39a): as
 * it was before the mark, or Planned for a mark from before that was
 * remembered. One of a task that is [anchored] is Missed instead of Planned
 * when its day is an earlier one, as nothing re-plans it.
 */
fun Occurrence.unmarkedDone(
    anchored: Boolean,
    now: Now,
): Occurrence {
    val before = beforeDone ?: BeforeDone(OccurrenceStatus.PLANNED)
    val missed = anchored && before.status == OccurrenceStatus.PLANNED && date < now.date
    return copy(
        status = if (missed) OccurrenceStatus.MISSED else before.status,
        waitingSince = before.waitingSince,
        beforeDone = null,
        takenBackAt = LocalDateTime(now.date, now.time),
    )
}
