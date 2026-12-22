package app.stow.client.checkins

import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveTargetDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.time.Instant

/**
 * The morning note (spec 004 AC-16; plan 004 "checkins/MorningNote.kt"): when
 * it comes and its three counts. It holds no task text.
 */
data class MorningNote(
    val at: Instant,
    val moved: Int,
    val waiting: Int,
    val today: Int,
)

/**
 * The morning note for [date] at the plan's follow-up level, or null when that
 * level sends none (Light: only when something moved or entered the waiting
 * list; Daily: every morning; None: never). Pure and deterministic.
 *
 * It comes at the start of [date]'s waking hours and counts the tasks whose
 * latest planner move from the start of the previous day's waking hours
 * (included) to this one (excluded) went to a slot (moved) or to the waiting
 * list (waiting); Cancelled and Expired count in neither. Today is the
 * Planned occurrences dated [date] whose task is in the plan.
 */
fun morningNote(
    plan: ShownPlan,
    date: LocalDate,
    zone: TimeZone,
): MorningNote? {
    val level = plan.reminders.followUp
    if (level == FollowUpLevel.NONE) return null
    val days = CheckInDays(plan, zone)
    val at = days.wakingStart(date)
    val window = days.wakingStart(date.minus(1, DateTimeUnit.DAY))..<at
    val taskIds = plan.tasks.mapTo(HashSet()) { it.id }
    val latest =
        plan.moves
            .filter { it.actor == ActorDto.PLANNER && it.madeAt in window && it.taskId in taskIds }
            .groupBy { it.taskId }
            .values
            .map { moves -> moves.maxWith(compareBy<MoveDto> { it.madeAt }.thenBy { it.id }) }
    val moved = latest.count { it.to is MoveTargetDto.Slot }
    val waiting = latest.count { it.to == MoveTargetDto.Waiting }
    val today =
        plan.occurrences.count {
            it.date == date && it.status == OccurrenceStatus.PLANNED && it.taskId in taskIds
        }
    val quiet = level == FollowUpLevel.LIGHT && moved == 0 && waiting == 0
    return if (quiet) null else MorningNote(at = at, moved = moved, waiting = waiting, today = today)
}
