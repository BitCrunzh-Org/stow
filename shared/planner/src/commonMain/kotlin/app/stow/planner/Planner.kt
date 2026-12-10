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
     * Re-plans what is due at `now` (AC-11 to AC-16): checks what is due, then
     * places the due occurrences one at a time in placement order (AC-15),
     * each in its nearest fitting slot, making room when it cannot otherwise
     * be placed in time (AC-16). An occurrence with no slot is set Waiting.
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
    private val due: List<Int>
    private val locked = mutableSetOf<Int>()
    private val moves = mutableListOf<Move>()

    init {
        val check = checkDue(input)
        working = check.occurrences.toMutableList()
        val dueSet = check.toReplan.toSet()
        val order = placementOrder(input.tasks)
        due =
            input.occurrences.indices
                .filter { input.occurrences[it] in dueSet }
                .sortedWith { a, b -> order.compare(working[a], working[b]) }
    }

    fun run(): PlanResult {
        due.forEach(::place)
        return PlanResult(working.toList(), moves.toList())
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

    /** Moves the occurrence at [index] to [slot], or to the waiting list when there is none, and records why. */
    private fun moveTo(
        index: Int,
        slot: Slot?,
        reason: MoveReason,
    ) {
        val from = working[index]
        val target: MoveTarget
        if (slot == null) {
            val since = LocalDateTime(input.now.date, input.now.time)
            working[index] = from.copy(status = OccurrenceStatus.WAITING, waitingSince = since)
            target = MoveTarget.Waiting
        } else {
            working[index] = from.movedTo(slot.date, slot.time)
            target = slot
        }
        moves += Move(from.taskId, Slot(from.date, from.time), target, reason, Actor.PLANNER)
    }
}
