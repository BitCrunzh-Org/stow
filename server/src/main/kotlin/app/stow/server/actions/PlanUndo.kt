package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.RejectReason
import app.stow.domain.Occurrence
import app.stow.domain.TaskId
import app.stow.planner.Actor
import app.stow.planner.Move
import app.stow.planner.MoveReason
import app.stow.planner.MoveTarget
import app.stow.planner.Planner
import app.stow.planner.Slot
import app.stow.server.store.MoveRows
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PushId
import app.stow.server.store.TaskStore
import kotlin.time.Instant

/**
 * Undoes stored moves (AC-15) as `Planner.undoMoves` does, last first, and
 * stores one move per undone move with reason Undo. Every function must run
 * inside the caller's transaction, after the account row is locked.
 */
internal class PlanUndo(
    private val tasks: TaskStore,
    private val runs: PlanRuns,
) {
    /** Undoes what [action] by [by] names; the reason when it does not apply. */
    fun apply(
        by: Acting,
        action: Action.UndoMoves,
        at: Instant,
    ): RejectReason? =
        when (val push = action.pushActionId) {
            null -> undoMoves(by, action.moveIds.distinct(), at)
            else -> undoPush(by, PushId(by.resultsId, push), at)
        }

    /**
     * Rejected if a move is not the account's, if its task is Anchored now
     * (AC-18), or if none of them can be undone any more.
     */
    private fun undoMoves(
        by: Acting,
        ids: List<Long>,
        at: Instant,
    ): RejectReason? {
        val moves = MoveRows.byIds(by.userId, ids)
        val anchored = anchoredTasks(by.userId)
        val plan = runs.load(by.userId, at)
        return when {
            moves.size != ids.size || plan == null -> RejectReason.TASK_NOT_FOUND
            moves.any { it.taskId in anchored } -> RejectReason.ANCHORED
            else -> putBack(by, plan, moves, at)
        }
    }

    /**
     * Undoes everything [push] moved, on the day that was pushed only (spec
     * 005 AC-34). A task that is Anchored by now stays, and the answer does not
     * tell, as it may be a private one. An unknown push, a late undo and one
     * that puts nothing back all give the same reason.
     */
    private fun undoPush(
        by: Acting,
        push: PushId,
        at: Instant,
    ): RejectReason? {
        val moves = MoveRows.ofPush(by.userId, push)
        val plan = if (moves.isEmpty()) null else runs.load(by.userId, at)
        if (plan == null || moves.any { dayOf(by.userId, it.madeAt) != plan.input.now.date }) {
            return RejectReason.NOT_APPLICABLE
        }
        val anchored = anchoredTasks(by.userId)
        return putBack(by, plan, moves.filter { it.taskId !in anchored }, at)
    }

    /** Undoes [moves] in [plan] and stores the result, or gives the reason when nothing can be put back. */
    private fun putBack(
        by: Acting,
        plan: LoadedPlan,
        moves: List<MoveDto>,
        at: Instant,
    ): RejectReason? {
        val (occurrences, undone) = undoEach(plan, moves, by.actor, at)
        if (undone.isEmpty()) return RejectReason.NOT_APPLICABLE
        plan.changes(occurrences).forEach { OccurrenceRows.update(by.userId, it, at) }
        MoveRows.insert(by.userId, undone, by.helperId)
        return null
    }

    private fun anchoredTasks(accountId: Long): Set<String> =
        tasks
            .allInTransaction(accountId)
            .filter { it.anchored }
            .map { it.id }
            .toSet()

    /** The occurrences after undoing [moves] one at a time, last first, and an Undo move for each one undone. */
    private fun undoEach(
        plan: LoadedPlan,
        moves: List<MoveDto>,
        actor: ActorDto,
        at: Instant,
    ): Pair<List<Occurrence>, List<MoveDto>> {
        var current = plan.input.occurrences
        val undone = mutableListOf<MoveDto>()
        moves.asReversed().forEach { move ->
            val input = plan.input.copy(occurrences = current)
            val after = Planner.undoMoves(input, listOf(move.toPlannerMove())).occurrences
            val index = after.indices.firstOrNull { after[it] != current[it] } ?: return@forEach
            undone += moveBy(actor, current[index], after[index], MoveReasonDto.Undo, at)
            current = after
        }
        return current to undone
    }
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
