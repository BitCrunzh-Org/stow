package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.toDomain
import app.stow.client.store.ServerCopy
import app.stow.domain.CheckInKind
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import kotlinx.datetime.LocalDate

/**
 * The plan the views show: the server copy with the still-unsent actions
 * applied on top (AC-13, AC-16). [viewSettings] (spec 003 AC-49) are the
 * copy's with the last unsent `UpdateViewSettings` on top; null when neither
 * has any, and the views use the defaults then (T-11). [reminderSettings]
 * (spec 004 AC-3) follow the same rule. [checkIns] are the copy's check-ins
 * with the unsent answers on top (spec 004 AC-20); [signals] are the copy's.
 */
data class ShownPlan(
    val tasks: List<TaskDto>,
    val occurrences: List<OccurrenceDto>,
    val moves: List<MoveDto>,
    val settings: PlanSettingsDto?,
    val viewSettings: ViewSettingsDto? = null,
    val reminderSettings: ReminderSettingsDto? = null,
    val checkIns: List<CheckInDto> = emptyList(),
    val signals: List<SignalDto> = emptyList(),
) {
    /** The shown reminder settings as domain settings; the defaults when there are none (spec 004 AC-3). */
    val reminders: ReminderSettings get() = reminderSettings?.toDomain() ?: ReminderSettings()

    /** The kept answer or dismissal for this question; null when it was never answered or dismissed (AC-20). */
    fun checkIn(
        kind: CheckInKind,
        taskId: String?,
        date: LocalDate,
    ): CheckInDto? = checkIns.firstOrNull { it.kind == kind && it.taskId == taskId && it.date == date }

    /** True when this question was answered or dismissed, so it must not be asked again (AC-20). */
    fun wasAsked(
        kind: CheckInKind,
        taskId: String?,
        date: LocalDate,
    ): Boolean = checkIn(kind, taskId, date) != null
}

/**
 * Local apply (plan 003 "sync/LocalApply.kt"): pure and deterministic.
 *
 * The unsent actions are applied to the server copy in the order they were
 * made, by the same rules the server uses. An action that no longer applies
 * (the server would reject it) is left out, and the actions after it still
 * apply (AC-16). The phone never re-plans on its own (AC-18): the only
 * planner runs here are the push, the postpone to another day and the undo
 * of moves the user asked for.
 * Moves are shown as the server stored them; local changes add none, as only
 * the server gives moves the ids Undo needs.
 */
object LocalApply {
    /** The shown plan for [copy] with [unsent] on top; [now] is the local date and time in the plan's time zone. */
    fun shownPlan(
        copy: ServerCopy,
        unsent: List<Action>,
        now: Now,
    ): ShownPlan {
        val start =
            ShownPlan(
                tasks = copy.tasks,
                occurrences = copy.occurrences,
                moves = copy.moves,
                settings = copy.settings,
                viewSettings = copy.viewSettings,
                reminderSettings = copy.reminderSettings,
                checkIns = copy.checkIns,
                signals = copy.signals,
            )
        return unsent.fold(start) { plan, action -> plan.applied(action, now) ?: plan }
    }
}

/** [this] plan with [action] applied, or null when the action does not apply to it. */
private fun ShownPlan.applied(
    action: Action,
    now: Now,
): ShownPlan? =
    when (action) {
        is Action.AddTask -> addTask(action.task, now)

        is Action.EditTask -> editTask(action.task, now)

        is Action.DeleteTask -> deleteTask(action.taskId)

        is Action.Unanchor -> unanchor(action.taskId)

        is Action.PushRestOfToday -> push(action.date, now)

        is Action.UndoMoves -> undo(action.moveIds, now)

        is Action.UpdatePlanSettings -> copy(settings = action.settings)

        is Action.UpdateViewSettings -> copy(viewSettings = action.settings)

        is Action.UpdateReminderSettings -> updateReminderSettings(action)

        is Action.AnswerCheckIn -> answerCheckIn(action)

        is Action.MarkSubtask -> markSubtask(action, now)

        is Action.MarkDone,
        is Action.UnmarkDone,
        is Action.MarkSkipped,
        is Action.PostponeReminder,
        is Action.MoveByHand,
        is Action.ReplanExpired,
        is Action.PostponeToAnotherDay,
        is Action.EditOccurrence,
        -> appliedToOccurrence(action, now)
    }

/** [this] plan with [action], one that names a single occurrence, applied; null when it does not apply. */
private fun ShownPlan.appliedToOccurrence(
    action: Action,
    now: Now,
): ShownPlan? =
    when (action) {
        is Action.MarkDone -> mark(action.taskId, action.repeatDate, OccurrenceStatus.DONE, now)
        is Action.UnmarkDone -> unmarkDone(action, now)
        is Action.MarkSkipped -> mark(action.taskId, action.repeatDate, OccurrenceStatus.SKIPPED, now)
        is Action.PostponeReminder -> postpone(action, now)
        is Action.MoveByHand -> moveByHand(action, now)
        is Action.ReplanExpired -> replanExpired(action, now)
        is Action.PostponeToAnotherDay -> postponeToAnotherDay(action, now)
        is Action.EditOccurrence -> editOccurrence(action)
        else -> null
    }
