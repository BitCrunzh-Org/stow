package app.stow.server.actions

import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertEvent
import app.stow.domain.helper.AlertKind
import app.stow.planner.PlanInput
import app.stow.planner.PlanResult
import app.stow.planner.Signal
import app.stow.planner.SignalKind

/** The signals of [result] that can give the helper an alert, each with the repeat date of its occurrence. */
internal fun alertEvents(
    plan: LoadedPlan,
    result: PlanResult,
): List<AlertEvent> =
    result.signals
        .flatMap { signal ->
            val kind = signal.kind.toAlertKind() ?: return@flatMap emptyList()
            plan.occurrences.indices
                .filter { result.occurrences[it].taskId == signal.taskId }
                .filter { gave(signal, plan.input.occurrences[it], result.occurrences[it], plan.input) }
                .map { AlertEvent(kind, signal.taskId, plan.occurrences[it].repeatDate) }
        }.distinct()

/** Whether an occurrence of the signal's task that was [before] and is now [after] is the one it is about. */
private fun gave(
    signal: Signal,
    before: Occurrence,
    after: Occurrence,
    input: PlanInput,
): Boolean =
    when (signal.kind) {
        SignalKind.ENTERED_WAITING_LIST -> {
            before.status != OccurrenceStatus.WAITING && after.status == OccurrenceStatus.WAITING
        }

        SignalKind.DONE_BY_AT_RISK -> {
            before != after && after.date == signal.date
        }

        SignalKind.KEEPS_SLIDING -> {
            before.moveCount < input.settings.askAfterMoves && after.moveCount >= input.settings.askAfterMoves
        }

        SignalKind.EXPIRED -> {
            false
        }
    }

private fun SignalKind.toAlertKind(): AlertKind? =
    when (this) {
        SignalKind.ENTERED_WAITING_LIST -> AlertKind.WAITING
        SignalKind.DONE_BY_AT_RISK -> AlertKind.DONE_BY_AT_RISK
        SignalKind.KEEPS_SLIDING -> AlertKind.KEEPS_SLIDING
        SignalKind.EXPIRED -> null
    }
