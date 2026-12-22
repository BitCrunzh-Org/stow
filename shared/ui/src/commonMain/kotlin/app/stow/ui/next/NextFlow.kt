package app.stow.ui.next

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.MovedMark
import app.stow.client.views.Moves
import app.stow.client.views.Next
import app.stow.client.views.NextTask
import app.stow.domain.Now
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalTime

/**
 * What the Next view shows: [next] is null until the plan is loaded; the
 * open Postpone sheet, the Undo bar and a refused choice's [problem]; [marks]
 * the moved marks by occurrence id, empty while Next's Moved mark detail is
 * off (AC-34, AC-35).
 */
data class NextState(
    val next: Next? = null,
    val postpone: PostponeSheet? = null,
    val undo: UndoOffer? = null,
    val problem: NextProblem? = null,
    val marks: Map<String, MovedMark> = emptyMap(),
)

/**
 * The Next view's state holder (plan 003 `next`; AC-22, AC-23, AC-24, AC-39).
 * The task comes from [NextTask] over the shown [plan] at [now], leaving out
 * this phone's snoozes; actions go to [enqueue] and Undo to [cancel].
 *
 * Only the held actions (Done, Skip, Skip today) get an Undo bar; the
 * Postpone sheet follows the [Postponer] rules. Every action works out the
 * state again itself.
 */
@Suppress("TooManyFunctions") // one entry point per user action on the view, by design
class NextFlow(
    private val plan: StateFlow<ShownPlan?>,
    private val now: () -> Now,
    private val enqueue: suspend (Action) -> Action,
    private val cancel: suspend (String) -> Boolean,
    private val snoozes: SnoozeKeeper,
) {
    private val shown = MutableStateFlow(NextState())
    private val lock = Mutex()
    private val postponer = Postponer(plan, now, enqueue, snoozes)

    val state: StateFlow<NextState> = shown.asStateFlow()

    /** Works out the shown task again (a new plan, or time has passed); ended snoozes are forgotten. */
    suspend fun refresh() =
        lock.withLock {
            snoozes.forgetEnded(now())
            recompute()
        }

    /** Done on the shown task (AC-23), with Undo (AC-39). */
    suspend fun done() =
        lock.withLock {
            val row = shown.value.next?.task ?: return@withLock
            val queued = enqueue(NextTask.done(row))
            shown.update { it.copy(postpone = null, undo = UndoOffer(queued.clientActionId), problem = null) }
            recompute()
        }

    /** Opens the Postpone sheet for the shown task (AC-24). */
    fun openPostpone() {
        val row = shown.value.next?.task ?: return
        val sheet = postponer.open(row) ?: return
        shown.update { it.copy(postpone = sheet, problem = null) }
    }

    /** Closes the Postpone sheet; nothing is sent. */
    fun closePostpone() {
        shown.update { it.copy(postpone = null, problem = null) }
    }

    /** Later today by [minutes] (see [Postponer.later]). */
    suspend fun later(minutes: Int) = lock.withLock { settle(postponer.later(shown.value.postpone, minutes)) }

    /** Later today until [time] (see [Postponer.pickTime]). */
    suspend fun pickTime(time: LocalTime) = lock.withLock { settle(postponer.pickTime(shown.value.postpone, time)) }

    /** Another day, or Skip today (see [Postponer.anotherDay]). */
    suspend fun anotherDay() = lock.withLock { settle(postponer.anotherDay(shown.value.postpone)) }

    /** Skip this time, with Undo. */
    suspend fun skip() = lock.withLock { settle(postponer.skip(shown.value.postpone)) }

    /** Takes the offered action back while its hold lasts; the bar goes either way. */
    suspend fun undo() =
        lock.withLock {
            val offer = shown.value.undo ?: return@withLock
            cancel(offer.clientActionId)
            shown.update { it.copy(undo = null) }
            recompute()
        }

    /** The Undo bar's time is over: it goes, and the action stays queued. */
    fun undoGone() {
        shown.update { it.copy(undo = null) }
    }

    private suspend fun settle(outcome: PostponeOutcome) {
        when (outcome) {
            PostponeOutcome.Ignored -> {
                Unit
            }

            PostponeOutcome.TimePassed -> {
                shown.update { it.copy(problem = NextProblem.TIME_PASSED) }
            }

            is PostponeOutcome.Made -> {
                shown.update { it.copy(postpone = null, undo = outcome.undo, problem = null) }
                recompute()
            }
        }
    }

    private suspend fun recompute() {
        val current = plan.value
        val next = current?.let { NextTask.of(it, now(), snoozes.snoozes(it)) }
        val marks = current?.let { Moves.marks(it, AppViewDto.NEXT) }.orEmpty()
        shown.update { it.copy(next = next, marks = marks) }
    }
}
