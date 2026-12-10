package app.stow.planner

import app.stow.domain.TaskId

/** Where a move put an occurrence: a [Slot], the waiting list, or cancelled. */
sealed interface MoveTarget {
    /** The occurrence found no slot and is waiting (AC-17). */
    data object Waiting : MoveTarget

    /** The occurrence was cancelled, for example still waiting when its next repeat arrived (AC-17). */
    data object Cancelled : MoveTarget
}

/** Why the planner moved an occurrence (AC-21). */
sealed interface MoveReason {
    /** Its slot or day passed undone and it was re-planned (AC-11, AC-12). */
    data object Automatic : MoveReason

    /** It was still waiting when the next occurrence of its series arrived, so it was cancelled (AC-17). */
    data object NextRepeatArrived : MoveReason

    /** It was moved aside to make room for an occurrence of [taskId] (AC-16). */
    data class MadeRoomFor(
        val taskId: TaskId,
    ) : MoveReason
}

/** Who made a move. */
enum class Actor { PLANNER, }

/** One move of an occurrence of [taskId] [from] its old slot [to] a new place, with its [reason] (AC-21). */
data class Move(
    val taskId: TaskId,
    val from: Slot,
    val to: MoveTarget,
    val reason: MoveReason,
    val actor: Actor,
)
