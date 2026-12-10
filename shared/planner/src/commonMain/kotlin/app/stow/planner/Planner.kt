package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimits
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import app.stow.domain.movedTo
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** Everything the planner looks at. [now] is always passed in; the planner never reads the clock. */
data class PlanInput(
    val now: Now,
    val tasks: List<Task>,
    val occurrences: List<Occurrence>,
    val limits: DayLimits,
    val waking: WakingHours,
    val busy: List<BusyBlock>,
    val settings: UserSettings,
)

/** The planner's output: every occurrence after planning, and every [moves] it made, each with its reason. */
data class PlanResult(
    val occurrences: List<Occurrence>,
    val moves: List<Move>,
)

/** The planner's public API: pure, deterministic functions of a [PlanInput]. */
object Planner {
    /**
     * Re-plans what is due at `now` (AC-11 to AC-18): checks what is due and
     * cancels waiting repeating occurrences whose next repeat has arrived, then
     * places the due and the waiting occurrences together, one at a time in
     * placement order (AC-15), each in its nearest fitting slot, making room
     * when it cannot otherwise be placed in time (AC-16). One with no slot goes
     * on its Done by day if it has one after today (AC-18), else it waits
     * (AC-17); one already waiting keeps the time it started waiting.
     * The caller runs this whenever room may have appeared.
     */
    fun replan(input: PlanInput): PlanResult = Replan(input).run()

    /** The energy, task count and load level of [date] (AC-7, AC-8). */
    fun dayLoad(
        input: PlanInput,
        date: LocalDate,
    ): DayLoad = app.stow.planner.dayLoad(input, date)
}

/** One run of [Planner.replan]. Occurrences are referred to by their index in the input list. */
private class Replan(
    private val input: PlanInput,
) {
    private val tasksById = input.tasks.associateBy { it.id }
    private val working: MutableList<Occurrence>
    private val toPlace: List<Int>
    private val locked = mutableSetOf<Int>()
    private val moves = mutableListOf<Move>()

    init {
        val check = checkDue(input)
        working = check.occurrences.toMutableList()
        val dueSet = check.toReplan.toSet()
        working.indices
            .filter { isWaitingAndMovable(it) && nextRepeatArrived(input.now, taskAt(it), working[it]) }
            .forEach(::cancel)
        val order = placementOrder(input.tasks)
        toPlace =
            working.indices
                .filter { input.occurrences[it] in dueSet || isWaitingAndMovable(it) }
                .sortedWith { a, b -> order.compare(working[a], working[b]) }
    }

    fun run(): PlanResult {
        toPlace.forEach(::place)
        return PlanResult(working.toList(), moves.toList())
    }

    /** Cancels the occurrence at [index] and records why (AC-17). */
    private fun cancel(index: Int) {
        val from = working[index]
        working[index] = from.copy(status = OccurrenceStatus.CANCELLED)
        val fromSlot = Slot(from.date, from.time)
        moves += Move(from.taskId, fromSlot, MoveTarget.Cancelled, MoveReason.NextRepeatArrived, Actor.PLANNER)
    }

    /** Anchored occurrences are never moved, not even off the waiting list. */
    private fun isWaitingAndMovable(index: Int): Boolean {
        val waiting = working[index].status == OccurrenceStatus.WAITING
        return waiting && !taskAt(index).anchored
    }

    private fun taskAt(index: Int): Task =
        tasksById[working[index].taskId] ?: error("No task for occurrence ${working[index].taskId.value}")

    /** The nearest slot for the occurrence at [index], with that occurrence itself left out. */
    private fun nearestFor(index: Int): Slot? =
        findSlot(input.copy(occurrences = working.filterIndexed { i, _ -> i != index }), taskAt(index))

    private fun place(index: Int) {
        locked += index
        val task = taskAt(index)
        val nearest = nearestFor(index)
        val room = if (mayMakeRoom(input.now, task, nearest)) findRoom(input, working, index, locked) else null
        if (room == null) {
            moveTo(index, nearest, MoveReason.Automatic)
            return
        }
        moveTo(index, room.slot, MoveReason.Automatic)
        locked += room.movedAside
        // Placed again by the same rules, but without making room in turn (one level only).
        val order = placementOrder(input.tasks)
        room.movedAside
            .sortedWith { a, b -> order.compare(working[a], working[b]) }
            .forEach { moveTo(it, nearestFor(it), MoveReason.MadeRoomFor(task.id)) }
    }

    /**
     * Moves the occurrence at [index] to [slot] and records why. With no slot it
     * goes on its Done by day (AC-18) or else to the waiting list (AC-17); one
     * already waiting then stays as it is, with no new move.
     */
    private fun moveTo(
        index: Int,
        slot: Slot?,
        reason: MoveReason,
    ) {
        val from = working[index]
        val target = slot ?: doneByFallback(input.now, taskAt(index), from)
        if (target == null && from.status == OccurrenceStatus.WAITING) return
        if (target == null) {
            val since = LocalDateTime(input.now.date, input.now.time)
            working[index] = from.copy(status = OccurrenceStatus.WAITING, waitingSince = since)
        } else {
            working[index] = from.movedTo(target.date, target.time)
        }
        moves += Move(from.taskId, Slot(from.date, from.time), target ?: MoveTarget.Waiting, reason, Actor.PLANNER)
    }
}
