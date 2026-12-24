package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.api.helper.HelperActivityKind
import app.stow.domain.CheckInAnswer
import app.stow.domain.OccurrenceStatus
import app.stow.server.store.CheckInRows
import app.stow.server.store.MoveRows
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.SubtaskDoneRows
import app.stow.server.store.TaskStore
import kotlinx.datetime.LocalDate

/** Tells what an action did, asked once it has been applied, in the same transaction. */
internal typealias Outcome = () -> List<HelperDid>

/**
 * Works out what a helper's action does to the plan of [userId], for the
 * user's Activity list (spec 005 AC-40). Inside the caller's transaction.
 */
internal class HelperActivityWatch(
    private val userId: Long,
    private val tasks: TaskStore,
) {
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

            is Action.MarkSkipped -> once(HelperActivityKind.SKIPPED, action.taskId, action.repeatDate)

            is Action.MoveByHand -> moved(action.taskId, action.repeatDate)

            is Action.PostponeToAnotherDay -> moved(action.taskId, action.repeatDate)

            is Action.ReplanExpired -> replanned(action)

            is Action.UndoMoves -> undone(action)

            is Action.MarkSubtask -> ticked(action)

            is Action.AnswerCheckIn -> answered(action)

            // Refused for every helper so far; T-12 decides how settings and push are listed.
            is Action.Unanchor,
            is Action.PostponeReminder,
            is Action.UpdatePlanSettings,
            is Action.UpdateViewSettings,
            is Action.UpdateReminderSettings,
            is Action.PushRestOfToday,
            -> error("A helper's change must be listed")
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
            if (after?.status == OccurrenceStatus.SKIPPED) {
                listOf(HelperDid(HelperActivityKind.SKIPPED, before.title, before.day))
            } else {
                val day = after?.takeIf { it.status == OccurrenceStatus.PLANNED }?.date
                listOf(HelperDid(HelperActivityKind.MOVED, before.title, day))
            }
        }
    }

    /** One entry for each time of a task that is put back, however many of its moves are undone. */
    private fun undone(action: Action.UndoMoves): Outcome {
        val taskIds = MoveRows.byIds(userId, action.moveIds).map { it.taskId }.toSet()
        val titles = taskIds.associateWith { task(it).title }
        val before = OccurrenceRows.all(userId).filter { it.taskId in taskIds }
        return {
            val after = OccurrenceRows.byIds(userId, before.map { it.id }).associateBy { it.id }
            before.filter { after[it.id] != it }.map {
                val title = it.overrides?.title ?: titles.getValue(it.taskId)
                HelperDid(HelperActivityKind.MOVE_UNDONE, title, after[it.id]?.date)
            }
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

    /** The first answer to a question is kept, so a later one changes nothing (spec 004 AC-20). */
    private fun answered(action: Action.AnswerCheckIn): Outcome {
        if (CheckInRows.has(userId, action.kind, action.taskId, action.date)) return nothing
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
