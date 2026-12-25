package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.api.helper.HelperActivityKind
import app.stow.domain.CheckInAnswer
import app.stow.domain.OccurrenceStatus
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.SubtaskDoneRows
import app.stow.server.store.TaskStore
import kotlinx.datetime.LocalDate

/** Tells what an action did, asked once it has been applied, in the same transaction. */
internal typealias Outcome = () -> List<HelperDid>

/**
 * Works out what an action by [helperId] does to the plan of [userId], for the
 * user's Activity list (spec 005 AC-40). Inside the caller's transaction.
 */
internal class HelperActivityWatch(
    private val userId: Long,
    private val helperId: Long,
    private val tasks: TaskStore,
) {
    private val moves = HelperMovesWatch(userId, helperId, tasks)
    private val settings = HelperSettingsWatch(userId)

    /**
     * Reads what [action] is about to change and gives how to tell what it did.
     * The titles are those from before the change. The action has been allowed,
     * so the tasks it names exist. Without `else`, so a new action cannot be
     * applied for a helper before it is decided how it is listed.
     */
    @Suppress("CyclomaticComplexMethod") // one branch per kind of action, by design
    fun before(action: Action): Outcome =
        when (action) {
            is Action.AddTask -> did(HelperActivityKind.ADDED, action.task.title, action.task.date)

            is Action.EditTask -> edited(action.task)

            is Action.DeleteTask -> did(HelperActivityKind.DELETED, task(action.taskId).title)

            is Action.EditOccurrence -> once(HelperActivityKind.EDITED_ONCE, action.taskId, action.repeatDate)

            is Action.MarkDone -> once(HelperActivityKind.DONE, action.taskId, action.repeatDate)

            is Action.UnmarkDone -> unmarked(action)

            is Action.MarkSkipped -> once(HelperActivityKind.SKIPPED, action.taskId, action.repeatDate)

            is Action.MoveByHand -> moved(action.taskId, action.repeatDate)

            is Action.PostponeToAnotherDay -> moved(action.taskId, action.repeatDate)

            is Action.ReplanExpired -> replanned(action)

            is Action.UndoMoves -> moves.undone(action)

            is Action.MarkSubtask -> ticked(action)

            is Action.AnswerCheckIn -> answered(action)

            is Action.PushRestOfToday -> moves.pushed(action)

            is Action.UpdatePlanSettings -> settings.plan(action.settings)

            is Action.UpdateViewSettings -> settings.view(action.settings)

            is Action.UpdateReminderSettings -> settings.reminders(action.settings)

            is Action.Unanchor,
            is Action.PostponeReminder,
            -> error("Only the user does this")
        }

    private fun edited(task: TaskDto): Outcome {
        val before = task(task.id)
        return did(HelperActivityKind.EDITED, before.title, task.date.takeIf { it != before.date })
    }

    /** One time of a task was marked or edited, which leaves it on its day. */
    private fun once(
        kind: HelperActivityKind,
        taskId: String,
        repeatDate: LocalDate,
    ): Outcome = shown(taskId, repeatDate).let { did(kind, it.title, it.day) }

    /** On the day it is back on, so none when it is on the waiting list again. */
    private fun unmarked(action: Action.UnmarkDone): Outcome =
        {
            val after = shown(action.taskId, action.repeatDate)
            listOf(HelperDid(HelperActivityKind.UNMARKED, after.title, after.day))
        }

    private fun replanned(action: Action.ReplanExpired): Outcome =
        did(HelperActivityKind.REPLANNED, shown(action.taskId, action.repeatDate).title)

    /** Another day for a daily task skips it this time (spec 003 AC-47), so what came of it tells the kind. */
    private fun moved(
        taskId: String,
        repeatDate: LocalDate,
    ): Outcome {
        val before = shown(taskId, repeatDate)
        return {
            val after = OccurrenceRows.find(userId, taskId, repeatDate)
            val (kind, day) =
                when (after?.status) {
                    OccurrenceStatus.SKIPPED -> HelperActivityKind.SKIPPED to before.day
                    OccurrenceStatus.WAITING -> HelperActivityKind.MOVED_TO_WAITING to null
                    OccurrenceStatus.CANCELLED -> HelperActivityKind.MOVED_CANCELLED to null
                    OccurrenceStatus.EXPIRED -> HelperActivityKind.MOVED_EXPIRED to null
                    else -> HelperActivityKind.MOVED to after?.date
                }
            listOf(HelperDid(kind, before.title, day))
        }
    }

    private fun ticked(action: Action.MarkSubtask): Outcome {
        val occurrence = OccurrenceRows.find(userId, action.taskId, action.repeatDate)
        val done =
            occurrence != null &&
                action.subtaskId in SubtaskDoneRows.attachTo(userId, listOf(occurrence)).single().subtasksDone
        if (done == action.done) return nothing
        val subtask = task(action.taskId).subtasks.firstOrNull { it.id == action.subtaskId }
        val kind = if (action.done) HelperActivityKind.SUBTASK_TICKED else HelperActivityKind.SUBTASK_UNTICKED
        val shown = shown(action.taskId, action.repeatDate)
        return did(kind, shown.title, shown.day, subtask?.title)
    }

    /** One entry for the answer, and none for what it did to the task (AC-39). */
    private fun answered(action: Action.AnswerCheckIn): Outcome {
        val kind =
            when (action.answer) {
                CheckInAnswer.KEEP -> HelperActivityKind.SLIDING_KEEP

                CheckInAnswer.SMALLER -> HelperActivityKind.SLIDING_SMALLER

                CheckInAnswer.LET_GO -> HelperActivityKind.SLIDING_LET_GO

                null -> HelperActivityKind.SLIDING_DISMISSED

                CheckInAnswer.YES,
                CheckInAnswer.NO,
                CheckInAnswer.LIGHTER,
                CheckInAnswer.AS_PLANNED,
                CheckInAnswer.HEAVIER,
                -> error("Only the user answers this question")
            }
        return did(kind, task(checkNotNull(action.taskId)).title)
    }

    private fun task(taskId: String): TaskDto = checkNotNull(tasks.getInTransaction(userId, taskId))

    /** One time of a task as shown now: with its own title, if it has one, and on no day while it waits. */
    private class Shown(
        val title: String,
        val day: LocalDate?,
    )

    private fun shown(
        taskId: String,
        repeatDate: LocalDate,
    ): Shown {
        // One that is not stored yet is made from its task by the action, on its own day.
        val occurrence = OccurrenceRows.find(userId, taskId, repeatDate)
        return Shown(
            title = occurrence?.overrides?.title ?: task(taskId).title,
            day = if (occurrence?.status == OccurrenceStatus.WAITING) null else occurrence?.date ?: repeatDate,
        )
    }

    private companion object {
        val nothing: Outcome = { emptyList() }
    }
}

/** An action that does one thing, whatever comes of it. */
private fun did(
    kind: HelperActivityKind,
    title: String,
    day: LocalDate? = null,
    subtask: String? = null,
): Outcome = { listOf(HelperDid(kind, title, day, subtask)) }
