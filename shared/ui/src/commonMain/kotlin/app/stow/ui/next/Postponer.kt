package app.stow.ui.next

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.Postpone
import app.stow.client.views.PostponeChoices
import app.stow.client.views.PostponeEffect
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import kotlinx.coroutines.flow.StateFlow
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

/** What a choice in the Postpone sheet came to. */
sealed interface PostponeOutcome {
    /** Not a choice the sheet offers (or no sheet is open): nothing was sent and the sheet stays. */
    data object Ignored : PostponeOutcome

    /** The picked time is not after now: nothing was sent and the sheet stays. */
    data object TimePassed : PostponeOutcome

    /** The choice was made; the sheet closes, and a Skip gets the Undo bar [undo]. */
    data class Made(
        val undo: UndoOffer?,
    ) : PostponeOutcome
}

/**
 * The Postpone sheet's rules (AC-24), shared by the Next and Today views over
 * the shown [plan] at [now]; actions go to [enqueue].
 *
 * - Only a Skip (Skip this time, Skip today) gets an Undo bar.
 * - A picked time that is not after now is refused with [PostponeOutcome.TimePassed].
 * - An Anchored task is never moved: a picked time or Another day on it does nothing.
 * - Later today on a task open for the day is a snooze on this phone only ([snoozes]).
 *
 * Callers take turns (each flow holds its own lock around these calls).
 */
class Postponer(
    private val plan: StateFlow<ShownPlan?>,
    private val now: () -> Now,
    private val enqueue: suspend (Action) -> Action,
    private val snoozes: SnoozeKeeper,
) {
    /** The sheet for [row], or null when the row is no longer in the plan. */
    fun open(row: TodayRow): PostponeSheet? =
        find(row)?.let { (task, occurrence) -> PostponeSheet(row, Postpone.choices(task, occurrence)) }

    /** Later today by [minutes]: a postponed reminder, or a snooze for a task open for the day. */
    suspend fun later(
        sheet: PostponeSheet?,
        minutes: Int,
    ): PostponeOutcome =
        on(sheet) { open, task, occurrence ->
            if (minutes in open.choices.laterMinutes) {
                apply(Postpone.later(task, occurrence, minutes, now()))
            } else {
                PostponeOutcome.Ignored
            }
        }

    /** Later today until [time]; refused when [time] is not after now; never for an Anchored task. */
    suspend fun pickTime(
        sheet: PostponeSheet?,
        time: LocalTime,
    ): PostponeOutcome =
        on(sheet) { open, task, occurrence ->
            val at = now()
            when {
                !open.choices.pickATime || task.anchored -> PostponeOutcome.Ignored
                time <= at.time -> PostponeOutcome.TimePassed
                else -> apply(Postpone.atTime(task, occurrence, time, at))
            }
        }

    /** Another day, or Skip today (with Undo) for a task that repeats every day; never for an Anchored task. */
    suspend fun anotherDay(sheet: PostponeSheet?): PostponeOutcome =
        on(sheet) { open, task, occurrence ->
            if (open.choices.anotherDay == null || task.anchored) {
                PostponeOutcome.Ignored
            } else {
                apply(PostponeEffect.Send(Postpone.anotherDay(task, occurrence)))
            }
        }

    /** Skip this time, with Undo. */
    suspend fun skip(sheet: PostponeSheet?): PostponeOutcome =
        on(sheet) { _, task, occurrence -> apply(PostponeEffect.Send(Postpone.skip(task, occurrence))) }

    /** [choose] for the open [sheet]'s task and occurrence; Ignored without a sheet or when its row is gone. */
    private inline fun on(
        sheet: PostponeSheet?,
        choose: (PostponeSheet, TaskDto, OccurrenceDto) -> PostponeOutcome,
    ): PostponeOutcome {
        val (task, occurrence) = sheet?.let { find(it.row) } ?: return PostponeOutcome.Ignored
        return choose(sheet, task, occurrence)
    }

    private suspend fun apply(effect: PostponeEffect): PostponeOutcome =
        when (effect) {
            is PostponeEffect.Send -> {
                val queued = enqueue(effect.action)
                PostponeOutcome.Made(if (queued is Action.MarkSkipped) UndoOffer(queued.clientActionId) else null)
            }

            is PostponeEffect.Snooze -> {
                plan.value?.let { snoozes.keep(effect.snooze, it) }
                PostponeOutcome.Made(null)
            }
        }

    private fun find(row: TodayRow): Pair<TaskDto, OccurrenceDto>? =
        plan.value?.let { current ->
            current.occurrences
                .firstOrNull { it.id == row.occurrenceId }
                ?.let { occurrence -> current.tasks.firstOrNull { it.id == occurrence.taskId }?.to(occurrence) }
        }
}
