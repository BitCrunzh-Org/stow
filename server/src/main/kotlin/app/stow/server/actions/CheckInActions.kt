package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.CheckInDto
import app.stow.api.RejectReason
import app.stow.api.toDomain
import app.stow.server.store.CheckInRows
import app.stow.server.store.TaskStore
import kotlin.time.Instant

/**
 * Applies `AnswerCheckIn` (spec 004 AC-17 to AC-20) inside the caller's
 * transaction, after the account row is locked.
 *
 * The first answer or dismissal for a key (account, kind, task or none, day)
 * is stored; a later one is applied but changes nothing, so a question is
 * never asked twice. It never changes the plan itself, so it needs no plan
 * settings; what a helper's answer also does is [Checked.Allowed.then]. A
 * question about a task the account does not have is rejected.
 * [watch] is told of an answer only when it is stored.
 */
internal class CheckInActions(
    private val tasks: TaskStore,
    private val watch: PlanWatch,
) {
    /** The result of [action], or null when it is not an `AnswerCheckIn`. */
    fun applyInTransaction(
        accountId: Long,
        action: Action,
        now: Instant,
    ): ActionResult? {
        if (action !is Action.AnswerCheckIn) return null
        val taskId = action.taskId
        return if (taskId != null && !tasks.existsInTransaction(accountId, taskId)) {
            ActionResult.Rejected(action.clientActionId, RejectReason.TASK_NOT_FOUND)
        } else {
            val checkIn = CheckInDto(action.kind, taskId, action.date, action.answer)
            if (CheckInRows.putIfAbsent(accountId, checkIn, now)) {
                watch.changed(accountId, now, answers = listOf(checkIn.toDomain()))
            }
            ActionResult.Applied(action.clientActionId)
        }
    }
}
