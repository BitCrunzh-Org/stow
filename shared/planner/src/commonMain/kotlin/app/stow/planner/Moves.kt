package app.stow.planner

import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskId
import kotlinx.datetime.LocalDate

/** Where a move put an occurrence: a [Slot], the waiting list, cancelled, or expired. */
sealed interface MoveTarget {
    /** The occurrence found no slot and is waiting (AC-17). */
    data object Waiting : MoveTarget

    /** The occurrence was cancelled, for example still waiting when its next repeat arrived (AC-17). */
    data object Cancelled : MoveTarget

    /** The occurrence was not done when its Done by day ended and is Expired (AC-18a). */
    data object Expired : MoveTarget
}

/** Why the planner moved an occurrence (AC-21). */
sealed interface MoveReason {
    /** Its slot or day passed undone and it was re-planned (AC-11, AC-12). */
    data object Automatic : MoveReason

    /** The user pushed the rest of the day, and it was placed again starting tomorrow (AC-20). */
    data object Push : MoveReason

    /**
     * It was still waiting, or due again, when the next occurrence of its series
     * arrived, so it was cancelled (AC-17, AC-19).
     */
    data object NextRepeatArrived : MoveReason

    /**
     * It is a repeating occurrence whose only fitting slots were within the
     * task's cancel near next repeat days of its series' next occurrence on
     * [nextDate], or on or after it, so it was cancelled instead of moved (AC-19).
     */
    data class NearNextRepeat(
        val nextDate: LocalDate,
    ) : MoveReason

    /** Its Done by day ended before it was done, so it expired (AC-18a). */
    data object DoneByPassed : MoveReason

    /** The user postponed it to another day ("Udsat", spec 003 AC-47). */
    data object Postponed : MoveReason

    /** It was moved aside to make room for an occurrence of [taskId] (AC-16). */
    data class MadeRoomFor(
        val taskId: TaskId,
    ) : MoveReason
}

/** Who made a move: the planner on its own, or the user or a helper who asked for it (AC-21). */
enum class Actor { PLANNER, USER, HELPER }

/** One move of an occurrence of [taskId] [from] its old slot [to] a new place, with its [reason] (AC-21). */
data class Move(
    val taskId: TaskId,
    val from: Slot,
    val to: MoveTarget,
    val reason: MoveReason,
    val actor: Actor,
)

/**
 * Undoes [moves] (AC-20, AC-21). The occurrences in [input] are the state
 * after the moves; the moves are undone last first, so a task moved twice
 * goes back step by step.
 *
 * The occurrence a move put in a [Slot] is the one of its task in that slot,
 * still Planned; one a move put on the waiting list is its task's Waiting
 * occurrence. It goes back to the move's old slot as Planned, with one move
 * fewer counted for a move to a slot (moves to the waiting list are not
 * counted), or, if that day has passed, on today at the old time.
 *
 * A move whose occurrence is no longer where the move put it (done, moved
 * again, and so on), or that cancelled or expired an occurrence, is left as it
 * is: undoing an expiry is not supported, as re-planning an expired occurrence
 * by hand belongs to a later slice (AC-18a).
 * Undoing is the user's action, not a planner move, so no moves are returned;
 * the caller records the undo in the history. Nor are signals returned.
 */
internal fun undo(
    input: PlanInput,
    moves: List<Move>,
): PlanResult {
    val working = input.occurrences.toMutableList()
    moves.asReversed().forEach { move ->
        val index = working.indexOfFirst { it.taskId == move.taskId && isWhereMovePutIt(it, move.to) }
        if (index < 0) return@forEach
        val occurrence = working[index]
        val date = maxOf(move.from.date, input.now.date)
        val moveCount = if (move.to is Slot) occurrence.moveCount - 1 else occurrence.moveCount
        working[index] =
            occurrence.copy(
                date = date,
                time = move.from.time,
                status = OccurrenceStatus.PLANNED,
                moveCount = moveCount.coerceAtLeast(0),
                waitingSince = null,
            )
    }
    return PlanResult(working.toList(), emptyList(), emptyList())
}

private fun isWhereMovePutIt(
    occurrence: Occurrence,
    to: MoveTarget,
): Boolean {
    val inSlot = Slot(occurrence.date, occurrence.time) == to
    return when (occurrence.status) {
        OccurrenceStatus.PLANNED -> inSlot
        OccurrenceStatus.WAITING -> to == MoveTarget.Waiting
        else -> false
    }
}
