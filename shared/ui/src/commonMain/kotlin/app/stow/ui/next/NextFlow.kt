package app.stow.ui.next

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.Next
import app.stow.client.views.NextTask
import app.stow.client.views.Postpone
import app.stow.client.views.PostponeChoices
import app.stow.client.views.PostponeEffect
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalTime

/** Why the Postpone sheet refused a choice. */
enum class NextProblem {
    /** The picked time is not later than now. */
    TIME_PASSED,
}

/** The open Postpone sheet (AC-24) for [row], with the [choices] it gets. */
data class PostponeSheet(
    val row: TodayRow,
    val choices: PostponeChoices,
)

/** The Undo bar (AC-39) for the held action [clientActionId]. */
data class UndoOffer(
    val clientActionId: String,
)

/**
 * What the Next view shows: [next] is null until the plan is loaded; the
 * open Postpone sheet, the Undo bar and a refused choice's [problem].
 */
data class NextState(
    val next: Next? = null,
    val postpone: PostponeSheet? = null,
    val undo: UndoOffer? = null,
    val problem: NextProblem? = null,
)

/**
 * The Next view's state holder (plan 003 `next`; AC-22, AC-23, AC-24, AC-39).
 * The task comes from [NextTask] over the shown [plan] at [now], leaving out
 * this phone's snoozes; actions go to [enqueue] and Undo to [cancel].
 *
 * - Only the held actions (Done, Skip, Skip today) get an Undo bar.
 * - A picked time that is not after now is refused with
 *   [NextProblem.TIME_PASSED]; nothing is sent and the sheet stays open.
 * - An Anchored task is never moved: a picked time or Another day on it does nothing.
 * - Later today on a task open for the day is a snooze on this phone only.
 *
 * Every action works out the state again itself.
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

    val state: StateFlow<NextState> = shown.asStateFlow()

    /** Works out the shown task again (a new plan, or time has passed). */
    suspend fun refresh() = lock.withLock { recompute() }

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
        val (task, occurrence) = find(row) ?: return
        shown.update { it.copy(postpone = PostponeSheet(row, Postpone.choices(task, occurrence)), problem = null) }
    }

    /** Closes the Postpone sheet; nothing is sent. */
    fun closePostpone() {
        shown.update { it.copy(postpone = null, problem = null) }
    }

    /** Later today by [minutes]: a postponed reminder, or a snooze for a task open for the day. */
    suspend fun later(minutes: Int) =
        lock.withLock {
            val (sheet, task, occurrence) = sheetTask() ?: return@withLock
            if (minutes !in sheet.choices.laterMinutes) return@withLock
            apply(Postpone.later(task, occurrence, minutes, now()))
        }

    /** Later today until [time]; refused when [time] is not after now; never for an Anchored task. */
    suspend fun pickTime(time: LocalTime) =
        lock.withLock {
            val (sheet, task, occurrence) = sheetTask() ?: return@withLock
            if (!sheet.choices.pickATime || task.anchored) return@withLock
            val at = now()
            if (time <= at.time) {
                shown.update { it.copy(problem = NextProblem.TIME_PASSED) }
                return@withLock
            }
            apply(Postpone.atTime(task, occurrence, time, at))
        }

    /** Another day, or Skip today (with Undo) for a task that repeats every day; never for an Anchored task. */
    suspend fun anotherDay() =
        lock.withLock {
            val (sheet, task, occurrence) = sheetTask() ?: return@withLock
            if (sheet.choices.anotherDay == null || task.anchored) return@withLock
            apply(PostponeEffect.Send(Postpone.anotherDay(task, occurrence)))
        }

    /** Skip this time, with Undo. */
    suspend fun skip() =
        lock.withLock {
            val (_, task, occurrence) = sheetTask() ?: return@withLock
            apply(PostponeEffect.Send(Postpone.skip(task, occurrence)))
        }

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

    private suspend fun apply(effect: PostponeEffect) {
        val undo =
            when (effect) {
                is PostponeEffect.Send -> {
                    val queued = enqueue(effect.action)
                    if (queued is Action.MarkSkipped) UndoOffer(queued.clientActionId) else null
                }

                is PostponeEffect.Snooze -> {
                    plan.value?.let { snoozes.keep(effect.snooze, it) }
                    null
                }
            }
        shown.update { it.copy(postpone = null, undo = undo, problem = null) }
        recompute()
    }

    private suspend fun recompute() {
        val current = plan.value
        val next = current?.let { NextTask.of(it, now(), snoozes.snoozes(it)) }
        shown.update { it.copy(next = next) }
    }

    private fun sheetTask(): Triple<PostponeSheet, TaskDto, OccurrenceDto>? =
        shown.value.postpone?.let { sheet ->
            find(sheet.row)?.let { (task, occurrence) -> Triple(sheet, task, occurrence) }
        }

    private fun find(row: TodayRow): Pair<TaskDto, OccurrenceDto>? =
        plan.value?.let { current ->
            current.occurrences
                .firstOrNull { it.id == row.occurrenceId }
                ?.let { occurrence -> current.tasks.firstOrNull { it.id == occurrence.taskId }?.to(occurrence) }
        }
}
