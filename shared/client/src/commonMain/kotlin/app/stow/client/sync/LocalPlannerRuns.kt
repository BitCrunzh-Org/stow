// Local apply of push, postpone to another day and undo, the only planner runs on the phone
// (AC-18; plan 003 "sync/LocalApply.kt").
@file:Suppress("ktlint:standard:filename")

package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.MoveDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.toBusyBlocks
import app.stow.api.toDayLimits
import app.stow.api.toDomain
import app.stow.api.toDto
import app.stow.api.toUserSettings
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskId
import app.stow.domain.coversEveryDay
import app.stow.planner.Actor
import app.stow.planner.Move
import app.stow.planner.MoveReason
import app.stow.planner.MoveTarget
import app.stow.planner.PlanInput
import app.stow.planner.Planner
import app.stow.planner.Slot
import kotlinx.datetime.LocalDate

/**
 * The plan ready for the planner: [input] holds the occurrences at [indices]
 * of the shown plan, in the order the server plans them (task id, then
 * repeat date). Occurrences without a known task are left out.
 */
private class Loaded(
    val indices: List<Int>,
    val input: PlanInput,
) {
    val anchored: Set<TaskId> =
        input.tasks
            .filter { it.anchored }
            .map { it.id }
            .toSet()
}

/** The plan ready for the planner at [now], or null without plan settings or with ones the domain refuses. */
private fun ShownPlan.load(now: Now): Loaded? {
    val settings = settings ?: return null
    val known = tasks.mapNotNull { it.toDomainOrNull() }.associateBy { it.id.value }
    val indices =
        occurrences.indices
            .filter { occurrences[it].taskId in known }
            .sortedWith(compareBy({ occurrences[it].taskId }, { occurrences[it].repeatDate }))
    val planned = indices.map { occurrences[it] }
    return try {
        val user = settings.toUserSettings()
        val input =
            PlanInput(
                now = now,
                tasks = planned.map { it.taskId }.distinct().map { known.getValue(it) },
                occurrences = planned.map { it.toDomain() },
                limits = settings.toDayLimits(),
                waking = user.wakingHours,
                busy = settings.toBusyBlocks(),
                settings = user,
            )
        Loaded(indices, input)
    } catch (ignored: IllegalArgumentException) {
        null
    }
}

/**
 * The plan with the planner's [after] (in the order of [loaded]) in place of
 * the planned occurrences, ids and subtask marks kept. The Anchored guard (AC-18): an
 * occurrence of an Anchored task keeps its day and time whatever it is given.
 */
private fun ShownPlan.withPlanned(
    loaded: Loaded,
    after: List<Occurrence>,
): ShownPlan {
    val updated = occurrences.toMutableList()
    loaded.indices.forEachIndexed { position, index ->
        val before = updated[index]
        val given = after[position]
        val kept = if (given.taskId in loaded.anchored) given.copy(date = before.date, time = before.time) else given
        // The marks are kept by repeat date, which a move does not change (spec 006 AC-4).
        updated[index] = kept.toDto(before.id, before.repeatDate).copy(subtasksDone = before.subtasksDone)
    }
    return copy(occurrences = updated)
}

/**
 * Pushes the rest of today with `Planner.pushRestOfDay` (AC-18, AC-28): only
 * on the user's today, so a push left over from another day pushes nothing.
 * Anchored tasks stay.
 */
internal fun ShownPlan.push(
    date: LocalDate,
    now: Now,
): ShownPlan? {
    val loaded = load(now)?.takeIf { date == now.date } ?: return null
    return withPlanned(loaded, Planner.pushRestOfDay(loaded.input, Actor.USER).occurrences)
}

/**
 * The push preview of the shown plan at [now] with `Planner.previewPushRestOfDay`
 * (AC-28): the occurrences that would move and those that stay, each in the
 * shown plan's order. Null without usable plan settings. Nothing is changed.
 */
internal fun ShownPlan.pushPreview(now: Now): Pair<List<OccurrenceDto>, List<OccurrenceDto>>? {
    val loaded = load(now) ?: return null
    val preview = Planner.previewPushRestOfDay(loaded.input)

    fun shown(picked: List<Occurrence>): List<OccurrenceDto> =
        positionsOf(picked, loaded.input.occurrences).map(loaded.indices::get).sorted().map(occurrences::get)
    return shown(preview.moving) to shown(preview.staying)
}

/** Positions in [all] of [picked], a sub-list of [all] in the same order (equal occurrences matched in turn). */
private fun positionsOf(
    picked: List<Occurrence>,
    all: List<Occurrence>,
): List<Int> {
    var from = 0
    return picked.map { occurrence ->
        val position = (from until all.size).first { all[it] == occurrence }
        from = position + 1
        position
    }
}

/**
 * Postpones one occurrence to another day with `Planner.postponeToAnotherDay`
 * (spec 003 AC-24, AC-47), with the server's guards: not applied when the
 * task or occurrence is unknown, the task is Anchored now, or the occurrence
 * is not Planned (Done, Skipped, Expired, and also Waiting or Missed, #96).
 * For a task that repeats every day it is applied as `MarkSkipped` of that
 * time instead (OQ-15 (b) #96).
 */
internal fun ShownPlan.postponeToAnotherDay(
    action: Action.PostponeToAnotherDay,
    now: Now,
): ShownPlan? {
    val task = tasks.firstOrNull { it.id == action.taskId }
    val stored = occurrences.firstOrNull { it.taskId == action.taskId && it.repeatDate == action.repeatDate }
    val applies = task != null && !task.anchored && stored?.status == OccurrenceStatus.PLANNED
    return when {
        !applies -> null
        task.repeat.toDomain().coversEveryDay -> mark(action.taskId, action.repeatDate, OccurrenceStatus.SKIPPED, now)
        else -> postponeByPushRules(stored, now)
    }
}

/** Places [stored] again by the push rules with `Planner.postponeToAnotherDay`; null when it is not in the plan. */
private fun ShownPlan.postponeByPushRules(
    stored: OccurrenceDto?,
    now: Now,
): ShownPlan? {
    val loaded = load(now) ?: return null
    val occurrence = loaded.indices.indexOfFirst { occurrences[it] == stored }.let(loaded.input.occurrences::getOrNull)
    return occurrence?.let { withPlanned(loaded, Planner.postponeToAnotherDay(loaded.input, it, now).occurrences) }
}

/**
 * Undoes the moves with [moveIds] as the server does: one at a time, last
 * first, with `Planner.undoMoves`. Not applied if the plan lacks one of the
 * moves, if a move's task is Anchored now (AC-18), or if none can be undone.
 */
internal fun ShownPlan.undo(
    moveIds: List<Long>,
    now: Now,
): ShownPlan? {
    val ids = moveIds.distinct()
    val named = moves.filter { it.id in ids }.sortedBy { it.id }
    val anchored = tasks.filter { it.anchored }.map { it.id }.toSet()
    val applies = named.size == ids.size && named.none { it.taskId in anchored }
    val loaded = load(now)?.takeIf { applies } ?: return null
    var current = loaded.input.occurrences
    named.asReversed().forEach { move ->
        val input = loaded.input.copy(occurrences = current)
        current = Planner.undoMoves(input, listOf(move.toPlannerMove())).occurrences
    }
    return if (current == loaded.input.occurrences) null else withPlanned(loaded, current)
}

/**
 * The stored move as the planner's [Move], for `Planner.undoMoves`, which
 * looks only at its task, old slot and target; its reason is not used there.
 */
private fun MoveDto.toPlannerMove(): Move {
    val target =
        when (val to = to) {
            is MoveTargetDto.Slot -> Slot(to.date, to.time)
            MoveTargetDto.Waiting -> MoveTarget.Waiting
            MoveTargetDto.Cancelled -> MoveTarget.Cancelled
            MoveTargetDto.Expired -> MoveTarget.Expired
        }
    return Move(TaskId(taskId), Slot(fromDate, fromTime), target, MoveReason.Automatic, Actor.PLANNER)
}
