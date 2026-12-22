package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.fitsKind
import app.stow.domain.ReminderSettings

/**
 * [this] plan with the reminder settings of [action] (spec 004 AC-3); null,
 * as the server refuses it, when its gentle repeats are outside 0 to 3.
 */
internal fun ShownPlan.updateReminderSettings(action: Action.UpdateReminderSettings): ShownPlan? =
    if (action.settings.gentleRepeats in ReminderSettings.GENTLE_REPEATS) {
        copy(reminderSettings = action.settings)
    } else {
        null
    }

/**
 * [this] plan with the answer or dismissal of [action] (spec 004 AC-17 to
 * AC-20), by the server's rules: null when the answer or task does not fit
 * the kind or names a task the plan does not have; unchanged when the
 * question already has an answer or dismissal (the first one is kept).
 * Answering never changes tasks, occurrences, moves or settings.
 */
internal fun ShownPlan.answerCheckIn(action: Action.AnswerCheckIn): ShownPlan? =
    when {
        !action.fitsKind() -> null
        action.taskId != null && tasks.none { it.id == action.taskId } -> null
        wasAsked(action.kind, action.taskId, action.date) -> this
        else -> copy(checkIns = checkIns + CheckInDto(action.kind, action.taskId, action.date, action.answer))
    }
