package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimits
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import app.stow.domain.movedTo
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus

/** Everything the planner looks at. [now] is always passed in; the planner never reads the clock. */
data class PlanInput(
    val now: Now,
    val tasks: List<Task>,
    val occurrences: List<Occurrence>,
    val limits: DayLimits,
    val waking: WakingHours,
    val busy: List<BusyBlock>,
    val settings: UserSettings,
    /**
     * Tasks the keeps-sliding question was already raised for (AC-23). The
     * planner keeps no memory between runs, so the caller stores this and
     * passes it in; no keeps-sliding signal is given for these tasks.
     */
    val keepsSlidingAsked: Set<TaskId> = emptySet(),
)

/**
 * The planner's output: every occurrence after planning, every [moves] it made,
 * each with its reason, and the [signals] for later slices (AC-23), in the
 * order the moves were made.
 */
data class PlanResult(
    val occurrences: List<Occurrence>,
    val moves: List<Move>,
    val signals: List<Signal>,
)

/** The planner's public API: pure, deterministic functions of a [PlanInput]. */
object Planner {
    /**
     * Re-plans what is due at `now` (AC-11 to AC-18a): checks what is due,
     * expires movable Planned and Waiting occurrences whose Done by day has
     * ended (AC-18a; they are never placed again), and cancels due or waiting
     * repeating occurrences whose next repeat has arrived (AC-17, AC-19), then
     * places the due and the waiting occurrences together, one at a time in
     * placement order (AC-15), each in its nearest fitting slot, making room
     * when it cannot otherwise be placed in time (AC-16). One with no slot goes
     * on its Done by day if it has one today or later (AC-18), else it waits
     * (AC-17); one already waiting keeps the time it started waiting.
     * A fixed-time one re-planned before its own day ends first gets a slot
     * later today, for which nothing is moved aside. If none fits, one with Done
     * by today stays where it is, which is no move, and any other goes to a later
     * day by the rules above (AC-10, AC-11).
     * One taken off today (pushed, or its fixed time passed) that is still
     * waiting is never placed later the same day, only from tomorrow on
     * (AC-10 with the owner's answer to #39, AC-20; see [takenOffToday]).
     * A repeating occurrence is never placed onto or past its next repeat, nor
     * on another day within its cancel near next repeat days of it; one that only
     * fits there is cancelled when that setting is on (AC-19). A time later the
     * same day is always allowed.
     * The caller runs this whenever room may have appeared.
     *
     * Signals (AC-23): expired for each expiry, entered waiting list when an occurrence newly waits,
     * Done by at risk when it goes on its Done by day, and keeps sliding when
     * a move takes it to [UserSettings.askAfterMoves] moves and its task is not
     * in [PlanInput.keepsSlidingAsked] (at most once per task per run).
     */
    fun replan(input: PlanInput): PlanResult = Replan(input, input.now.date, MoveReason.Automatic).runDue()

    /** What "Push the rest of today" would move and what stays (AC-20). See [previewPush]. */
    fun previewPushRestOfDay(input: PlanInput): PushPreview = previewPush(input)

    /**
     * Pushes the rest of today (AC-20): every Planned, movable occurrence on
     * today, including those with auto-move off, is placed by the re-planning
     * rules starting tomorrow, in placement order (AC-15), making room when it
     * cannot otherwise be placed in time (AC-16). One with no slot goes on its
     * Done by day if that is tomorrow or later (AC-18), else it waits (AC-17).
     * One whose Done by day has ended expires instead (AC-18a).
     * Anchored occurrences stay. Every placing move has reason [MoveReason.Push];
     * occurrences moved aside to make room keep reason [MoveReason.MadeRoomFor].
     * Both carry [actor], the one who pushed (AC-21, T-15); expiries and
     * cancellations stay the planner's. Signals (AC-23) are given as in [replan].
     */
    fun pushRestOfDay(
        input: PlanInput,
        actor: Actor,
    ): PlanResult {
        val tomorrow = input.now.date.plus(1, DateTimeUnit.DAY)
        return Replan(input, tomorrow, MoveReason.Push, actor).run(pushIndices(input))
    }

    /**
     * Postpones [occurrence], one of `input.occurrences`, to another day (spec
     * 003 AC-24 "Another day", AC-47): only that occurrence is placed again
     * by the push rules ([pushRestOfDay]) at [now], searching from tomorrow,
     * or from the day after its own day if that is later; never later today.
     * It lands on the first day with room, else on its Done by day (AC-18),
     * else on the waiting list (AC-17), waiting since [now]. Auto-move off makes
     * no difference, as the user asked for it. Its move has reason
     * [MoveReason.Postponed]; occurrences moved aside to make room keep reason
     * [MoveReason.MadeRoomFor]. Undo goes through [undoMoves].
     *
     * Only a Planned occurrence of a movable task is postponed (decision for
     * #96: Waiting and Missed ones are not); for any other occurrence,
     * including every Anchored one, the input comes back unchanged with no
     * moves (CLAUDE.md "Anchored tasks never move").
     */
    fun postponeToAnotherDay(
        input: PlanInput,
        occurrence: Occurrence,
        now: Now,
    ): PlanResult = postpone(input.copy(now = now), occurrence)

    /** Undoes [moves] on the occurrences in [input], which are the state after them (AC-20, AC-21). See [undo]. */
    fun undoMoves(
        input: PlanInput,
        moves: List<Move>,
    ): PlanResult = undo(input, moves)

    /**
     * When [occurrence], Planned and of the movable [task], has passed and
     * [replan] takes it, on the user's clock (AC-11, AC-12): the caller knows
     * from it when to run. The grace period after a mark as done was taken back
     * (spec 003 AC-39a) is not counted.
     */
    fun passesAt(
        task: Task,
        occurrence: Occurrence,
        settings: UserSettings,
    ): LocalDateTime = passesAt(task, occurrence, settings, settings.wakingHours)

    /** The energy, task count and load level of [date] (AC-7, AC-8). */
    fun dayLoad(
        input: PlanInput,
        date: LocalDate,
    ): DayLoad = app.stow.planner.dayLoad(input, date)

    /** The [dayLoad] of [date] and the part of it that comes from private tasks (spec 005 AC-18). */
    fun dayShare(
        input: PlanInput,
        date: LocalDate,
    ): DayShare = app.stow.planner.dayShare(input, date)
}

private fun postpone(
    input: PlanInput,
    occurrence: Occurrence,
): PlanResult {
    val index = input.occurrences.indexOf(occurrence)
    require(index >= 0) { "The occurrence to postpone is not in the plan" }
    val task = input.tasks.firstOrNull { it.id == occurrence.taskId }
    if (task == null || task.anchored || occurrence.status != OccurrenceStatus.PLANNED) {
        return PlanResult(input.occurrences, emptyList(), emptyList())
    }
    val tomorrow = input.now.date.plus(1, DateTimeUnit.DAY)
    val firstDay = maxOf(tomorrow, occurrence.date.plus(1, DateTimeUnit.DAY))
    return Replan(input, firstDay, MoveReason.Postponed).run(listOf(index))
}

/**
 * One planning run. Occurrences are referred to by their index in the input
 * list. Slots are searched from [firstDay] on, and each placed occurrence's
 * move has [reason]. Placing moves, and those that make room for them, are by
 * [actor].
 */
private class Replan(
    private val input: PlanInput,
    private val firstDay: LocalDate,
    private val reason: MoveReason,
    private val actor: Actor = Actor.PLANNER,
) {
    private val tasksById = input.tasks.associateBy { it.id }
    private val working: MutableList<Occurrence> = input.occurrences.toMutableList()
    private val locked = mutableSetOf<Int>()
    private val moves = mutableListOf<Move>()
    private val signals = mutableListOf<Signal>()
    private val keepsSlidingAsked = input.keepsSlidingAsked.toMutableSet()
    private val isExpiring: (Int) -> Boolean = { expiresNow(input, taskAt(it), working[it]) }
    private val limitAt: (Int) -> RepeatLimit? = { repeatLimit(taskAt(it), working[it], input.settings) }

    /**
     * The first day the occurrence at an index may be placed on: [firstDay], or
     * tomorrow if it was taken off today (AC-10, #39, AC-20, see [takenOffToday]).
     */
    private val firstDayFor: (Int) -> LocalDate = {
        val tomorrow = input.now.date.plus(1, DateTimeUnit.DAY)
        if (takenOffToday(input.now, working[it])) maxOf(firstDay, tomorrow) else firstDay
    }

    /** The input as planned so far, without the occurrence at an index. */
    private val without: (Int) -> PlanInput = { index ->
        input.copy(occurrences = working.filterIndexed { i, _ -> i != index })
    }

    /** Indices of fixed-time occurrences due because their time passed (AC-10, #17 and #18). */
    private val missed = mutableSetOf<Int>()

    /**
     * [Planner.replan]: the due check, expiring (AC-18a), cancelling, then
     * placing the due and waiting occurrences.
     */
    fun runDue(): PlanResult {
        val check = checkDue(input)
        check.occurrences.forEachIndexed { index, occurrence -> working[index] = occurrence }
        val dueSet = check.toReplan.toSet()
        missed += working.indices.filter { input.occurrences[it] in dueSet && input.occurrences[it].time != null }
        working.indices.filter { isExpiring(it) && !takenBackJustNow(input, working[it]) }.forEach(::expire)
        val isDue = { index: Int ->
            input.occurrences[index] in dueSet && working[index].status == OccurrenceStatus.PLANNED
        }
        val (arrived, toPlace) =
            working.indices
                .filter { isDue(it) || isWaitingAndMovable(it) }
                .partition { nextRepeatArrived(input.now, taskAt(it), working[it]) }
        arrived.forEach { cancel(it, MoveReason.NextRepeatArrived) }
        return placeAll(toPlace)
    }

    /**
     * [Planner.pushRestOfDay]: expires the occurrences at [indices] whose Done by
     * day has ended (AC-18a), then places the rest.
     */
    fun run(indices: List<Int>): PlanResult {
        val (expiring, toPlace) = indices.partition(isExpiring)
        expiring.forEach(::expire)
        return placeAll(toPlace)
    }

    /** Places the occurrences at [indices] in placement order (AC-15). */
    private fun placeAll(indices: List<Int>): PlanResult {
        val order = placementOrder(input.tasks)
        indices.sortedWith { a, b -> order.compare(working[a], working[b]) }.forEach(::place)
        return PlanResult(working.toList(), moves.toList(), signals.toList())
    }

    /** Expires the occurrence at [index] and records the move and the expired signal (AC-18a, AC-23). */
    private fun expire(index: Int) {
        val from = working[index]
        working[index] = from.copy(status = OccurrenceStatus.EXPIRED, waitingSince = null)
        val fromSlot = Slot(from.date, from.time)
        moves += Move(from.taskId, fromSlot, MoveTarget.Expired, MoveReason.DoneByPassed, Actor.PLANNER)
        signals += Signal(SignalKind.EXPIRED, from.taskId, from.date)
    }

    /** Cancels the occurrence at [index] and records the [reason] (AC-17, AC-19). */
    private fun cancel(
        index: Int,
        reason: MoveReason,
    ) {
        val from = working[index]
        working[index] = from.copy(status = OccurrenceStatus.CANCELLED)
        val fromSlot = Slot(from.date, from.time)
        moves += Move(from.taskId, fromSlot, MoveTarget.Cancelled, reason, Actor.PLANNER)
    }

    /**
     * Anchored occurrences are never moved, not even off the waiting list. One
     * whose mark as done was just taken back stays on it for the grace period
     * (spec 003 AC-39a).
     */
    private fun isWaitingAndMovable(index: Int): Boolean {
        val waiting = working[index].status == OccurrenceStatus.WAITING
        return waiting && !taskAt(index).anchored && !takenBackJustNow(input, working[index])
    }

    /** The task of the occurrence at [index], as it is planned for that occurrence ([forOccurrence]). */
    private fun taskAt(index: Int): Task {
        val occurrence = working[index]
        val task = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
        return task.forOccurrence(occurrence)
    }

    /**
     * The nearest slot for the occurrence at [index], with that occurrence itself
     * left out, no later than [lastDay]. One whose fixed time passed is searched
     * from its missed slot.
     */
    private fun nearestFor(
        index: Int,
        lastDay: LocalDate?,
    ): Slot? {
        val missedSlot = if (index in missed) input.occurrences[index].let { Slot(it.date, it.time) } else null
        return findSlot(without(index), taskAt(index), firstDayFor(index), missedSlot, lastDay)
    }

    /**
     * Places the occurrence at [index]. One that is re-planned the same day goes
     * later today if a slot fits; if not, one with Done by today stays as it is
     * (AC-10, AC-11).
     */
    private fun place(index: Int) {
        locked += index
        val task = taskAt(index)
        if (index in missed && isBeforeDayEnd(input, working[index])) {
            val laterToday = findSlotLaterToday(without(index), task, working[index])
            if (laterToday != null) moveTo(index, laterToday, reason)
            if (laterToday != null || task.doneBy == input.now.date) return
        }
        val lastDay = limitAt(index)?.lastDay
        val nearest = nearestFor(index, lastDay)
        val room =
            if (mayMakeRoom(input.now, task, nearest)) findRoom(input, working, index, locked, lastDay) else null
        if (room == null) {
            moveTo(index, nearest, reason)
            return
        }
        moveTo(index, room.slot, reason)
        locked += room.movedAside
        // Placed again by the same rules, but without making room in turn (one level only).
        val order = placementOrder(input.tasks)
        room.movedAside
            .sortedWith { a, b -> order.compare(working[a], working[b]) }
            .forEach { moveTo(it, nearestFor(it, limitAt(it)?.lastDay), MoveReason.MadeRoomFor(task.id)) }
    }

    /**
     * Moves the occurrence at [index] to [slot], found within its repeat limit
     * (AC-19), and records why. With no slot, a repeating occurrence with cancel
     * near next repeat on that fits only too close to, on or after its next
     * occurrence is cancelled instead (owner answer to #25). Otherwise it goes
     * on its Done by day if that is its first day ([firstDayFor]) or later
     * and within its repeat limit (AC-18), or else to the waiting list (AC-17); one already waiting
     * then stays as it is, with no new move. The move's signals (AC-23) are
     * recorded with it.
     */
    private fun moveTo(
        index: Int,
        slot: Slot?,
        reason: MoveReason,
    ) {
        val from = working[index]
        val limit = limitAt(index)
        val earliest = firstDayFor(index)
        if (slot == null && limit?.cancelNear == true && nearestFor(index, null) != null) {
            cancel(index, MoveReason.NearNextRepeat(limit.nextDate))
            return
        }
        val target =
            slot ?: doneByFallback(input.now, taskAt(index), from)?.takeIf {
                it.date >= earliest && (limit == null || it.date <= limit.lastDay)
            }
        if (target == null && from.status == OccurrenceStatus.WAITING) return
        if (target == null) {
            val since = LocalDateTime(input.now.date, input.now.time)
            working[index] = from.copy(status = OccurrenceStatus.WAITING, waitingSince = since)
        } else {
            working[index] = from.movedTo(target.date, target.time)
        }
        moves += Move(from.taskId, Slot(from.date, from.time), target ?: MoveTarget.Waiting, reason, actor)
        val onDoneByFallback = slot == null && target != null
        val askAfter = input.settings.askAfterMoves
        val found = signalsForMove(from, working[index], onDoneByFallback, askAfter, keepsSlidingAsked)
        found.filter { it.kind == SignalKind.KEEPS_SLIDING }.forEach { keepsSlidingAsked += it.taskId }
        signals += found
    }
}
