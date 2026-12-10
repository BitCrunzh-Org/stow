package app.stow.planner

import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskId
import kotlinx.datetime.LocalDate

/** The kinds of signal the planner returns for later slices to turn into alerts and notes (AC-23). */
enum class SignalKind {
    /** An occurrence newly went to the waiting list (AC-17). */
    ENTERED_WAITING_LIST,

    /** An occurrence found no slot before its Done by date and was put on its Done by day (AC-18). */
    DONE_BY_AT_RISK,

    /** An occurrence reached the "ask after" number of moves, the first time for its task. */
    KEEPS_SLIDING,

    /** A movable occurrence was not done when its Done by day ended and is Expired (AC-18a). */
    EXPIRED,
}

/**
 * Something a planning run noticed about an occurrence of [taskId] (AC-23).
 *
 * [date] is the occurrence's new date where it has one, else its old date:
 * - [SignalKind.DONE_BY_AT_RISK]: the Done by day the occurrence was put on;
 * - [SignalKind.KEEPS_SLIDING]: the day the move put it on;
 * - [SignalKind.ENTERED_WAITING_LIST]: a waiting occurrence has no new date,
 *   so the date it had before it went to the waiting list;
 * - [SignalKind.EXPIRED]: an expired occurrence has no new date, so its old date.
 */
data class Signal(
    val kind: SignalKind,
    val taskId: TaskId,
    val date: LocalDate,
)

/**
 * The signals for one move of an occurrence from [from] to [to] (AC-23).
 * [to] is the occurrence after the move; [onDoneByFallback] is true when it
 * went on its Done by day because no slot was found (AC-18).
 *
 * Keeps sliding fires when the move takes the occurrence's move count from
 * below [askAfterMoves] to it or above, unless its task is in [alreadyAsked]
 * (asked in an earlier run, which the caller stores, or earlier in this run).
 */
internal fun signalsForMove(
    from: Occurrence,
    to: Occurrence,
    onDoneByFallback: Boolean,
    askAfterMoves: Int,
    alreadyAsked: Set<TaskId>,
): List<Signal> =
    buildList {
        val enteredWaiting = from.status != OccurrenceStatus.WAITING && to.status == OccurrenceStatus.WAITING
        if (enteredWaiting) add(Signal(SignalKind.ENTERED_WAITING_LIST, to.taskId, from.date))
        if (onDoneByFallback) add(Signal(SignalKind.DONE_BY_AT_RISK, to.taskId, to.date))
        val reachedThreshold = from.moveCount < askAfterMoves && to.moveCount >= askAfterMoves
        if (reachedThreshold && to.taskId !in alreadyAsked) add(Signal(SignalKind.KEEPS_SLIDING, to.taskId, to.date))
    }
