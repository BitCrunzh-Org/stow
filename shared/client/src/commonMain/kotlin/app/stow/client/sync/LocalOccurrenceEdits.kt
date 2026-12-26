// Local apply of the actions on one occurrence (plan 003 "sync/LocalApply.kt").
@file:Suppress("ktlint:standard:filename")

package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.api.toDto
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TimeMode
import app.stow.domain.markedDone
import app.stow.domain.movedTo
import app.stow.domain.unmarkedDone
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus

private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR

/** Occurrences that can still be marked: not already done, skipped or cancelled (as on the server). */
private val MARKABLE =
    setOf(
        OccurrenceStatus.PLANNED,
        OccurrenceStatus.WAITING,
        OccurrenceStatus.MISSED,
        OccurrenceStatus.MOVED,
        OccurrenceStatus.EXPIRED,
    )

/** Occurrences that can be moved by hand; an Expired one goes back through ReplanExpired. */
private val MOVABLE_BY_HAND =
    setOf(OccurrenceStatus.PLANNED, OccurrenceStatus.WAITING, OccurrenceStatus.MISSED, OccurrenceStatus.MOVED)

/** An occurrence an action names, with its task and the plan settings. */
private class Target(
    val occurrence: OccurrenceDto,
    val task: TaskDto,
    val settings: PlanSettingsDto,
)

/**
 * The plan with the occurrence of [taskId] on [repeatDate] replaced by what
 * [change] gives, or null when the plan has no such task, occurrence or plan
 * settings, or [change] gives null (the action does not apply).
 */
private fun ShownPlan.changeOccurrence(
    taskId: String,
    repeatDate: LocalDate,
    change: (Target) -> OccurrenceDto?,
): ShownPlan? {
    val task = tasks.firstOrNull { it.id == taskId }
    val occurrence = occurrences.firstOrNull { it.taskId == taskId && it.repeatDate == repeatDate }
    val settings = settings
    if (task == null || occurrence == null || settings == null) return null
    return change(Target(occurrence, task, settings))?.let { changed ->
        copy(occurrences = occurrences.map { if (it === occurrence) changed else it })
    }
}

/** Marks done or skipped, also late up to the late-marking limit; a waiting one has no day to be late for. */
internal fun ShownPlan.mark(
    taskId: String,
    repeatDate: LocalDate,
    status: OccurrenceStatus,
    now: Now,
): ShownPlan? =
    changeOccurrence(taskId, repeatDate) { target ->
        val occurrence = target.occurrence
        val oldest = now.date.minus(target.settings.lateMarkingDays, DateTimeUnit.DAY)
        val tooLate = occurrence.status != OccurrenceStatus.WAITING && occurrence.date < oldest
        when {
            occurrence.status !in MARKABLE || tooLate -> null
            status == OccurrenceStatus.DONE -> occurrence.changed { markedDone() }
            else -> occurrence.copy(status = status, waitingSince = null)
        }
    }

/**
 * Takes a mark as done back (spec 003 AC-39a), up to the late-marking limit
 * back; one made on the waiting list has no day to be late for. The phone does
 * not re-plan it: the server does, not before the grace period has passed (AC-18).
 */
internal fun ShownPlan.unmarkDone(
    action: Action.UnmarkDone,
    now: Now,
): ShownPlan? =
    changeOccurrence(action.taskId, action.repeatDate) { target ->
        val occurrence = target.occurrence
        val tooLate = occurrence.isTooLateToUnmark(now, target.settings.lateMarkingDays)
        if (occurrence.status != OccurrenceStatus.DONE || tooLate) {
            null
        } else {
            occurrence.changed { unmarkedDone(target.task.anchored, now) }
        }
    }

/** Whether this Done occurrence is from before the late-marking limit; one marked on the waiting list never is. */
internal fun OccurrenceDto.isTooLateToUnmark(
    now: Now,
    lateMarkingDays: Int,
): Boolean {
    val oldest = now.date.minus(lateMarkingDays, DateTimeUnit.DAY)
    return beforeDone?.status != OccurrenceStatus.WAITING && date < oldest
}

/** This occurrence after [change]. The marks are kept by repeat date, which no change touches (spec 006 AC-4). */
private fun OccurrenceDto.changed(change: Occurrence.() -> Occurrence): OccurrenceDto =
    toDomain().change().toDto(id, repeatDate).copy(subtasksDone = subtasksDone)

/**
 * Postpones a Planned fixed-time reminder of today by the minutes asked, from
 * now or from its time or last postponed time if later. It stays in its slot.
 * A postpone past midnight does not apply.
 */
internal fun ShownPlan.postpone(
    action: Action.PostponeReminder,
    now: Now,
): ShownPlan? =
    changeOccurrence(action.taskId, action.repeatDate) { target ->
        val occurrence = target.occurrence
        val time = occurrence.time
        val applies = occurrence.status == OccurrenceStatus.PLANNED && occurrence.date == now.date && time != null
        val from = listOfNotNull(LocalTime(now.time.hour, now.time.minute), time, occurrence.postponedTo).max()
        val minute = from.hour * MINUTES_PER_HOUR + from.minute + action.minutes
        if (!applies || minute >= MINUTES_PER_DAY) {
            null
        } else {
            occurrence.copy(postponedTo = LocalTime(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR))
        }
    }

/**
 * Moves an occurrence by hand to any day from today on, also over capacity;
 * nothing else moves (AC-18). Never an Anchored task's occurrence. A task open
 * for the day stays without a time; a fixed-time one keeps its time unless a
 * new one is given.
 */
internal fun ShownPlan.moveByHand(
    action: Action.MoveByHand,
    now: Now,
): ShownPlan? =
    changeOccurrence(action.taskId, action.repeatDate) { target ->
        val stored = target.occurrence
        val time = if (target.task.timeMode == TimeMode.OPEN_FOR_DAY) null else action.toTime ?: stored.time
        val applies = !target.task.anchored && stored.status in MOVABLE_BY_HAND && action.toDate >= now.date
        if (applies) {
            stored.changed { movedTo(action.toDate, time).copy(handPlaced = true) }
        } else {
            null
        }
    }

/**
 * Puts an Expired occurrence of a task that is not Anchored on the waiting
 * list, ignoring its task's Done by date only this time. The phone does not
 * place it: the server's re-plan does (AC-18).
 */
internal fun ShownPlan.replanExpired(
    action: Action.ReplanExpired,
    now: Now,
): ShownPlan? =
    changeOccurrence(action.taskId, action.repeatDate) { target ->
        val occurrence = target.occurrence
        if (occurrence.status != OccurrenceStatus.EXPIRED || target.task.anchored) {
            null
        } else {
            val since = LocalDateTime(now.date, now.time)
            occurrence.copy(status = OccurrenceStatus.WAITING, waitingSince = since, ignoresDoneBy = true)
        }
    }

/**
 * Keeps the values changed for this one time (spec 003 AC-48), replacing any
 * earlier ones; an edit with every field empty makes the time the same as its
 * series again. The task and its other times stay as they are, and nothing
 * moves, also for an Anchored task. Not applied when the values are ones the
 * server refuses (such as energy 4), as the server refuses them too.
 */
internal fun ShownPlan.editOccurrence(action: Action.EditOccurrence): ShownPlan? =
    changeOccurrence(action.taskId, action.repeatDate) { target ->
        val overrides = action.overrides
        val usable =
            try {
                overrides?.toDomain()
                true
            } catch (ignored: IllegalArgumentException) {
                false
            }
        if (usable) target.occurrence.copy(overrides = overrides) else null
    }
