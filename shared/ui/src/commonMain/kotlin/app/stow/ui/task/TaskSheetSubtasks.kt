package app.stow.ui.task

import app.stow.client.views.NextTask
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock

/** The task sheet's subtasks (spec 006 AC-9, AC-11): ticks and the "Er hele opgaven færdig?" question. */
interface TaskSheetSubtasks {
    /**
     * Ticks or unticks [subtaskId] on the open occurrence: sends `MarkSubtask` with the opposite of the tick the
     * shown plan has, keeps the sheet open and asks the question when this tick made every subtask of a Planned
     * occurrence ticked. Sends nothing where the server would refuse it (AC-3).
     */
    suspend fun tickSubtask(subtaskId: String)

    /** "Ja, færdig" ([done]) does what Done does; "Ikke endnu" only closes the question; no question, nothing. */
    suspend fun answerDone(done: Boolean)

    /**
     * Reads the open sheet's ticks again from the shown plan (a sync pull); never asks the question. Closes a
     * [SheetQuestion] whose task is gone (spec 003 AC-37a).
     */
    fun refresh()
}

/** [TaskSheetSubtasks] over the task sheet's [core]. */
internal class TaskSheetSubtasksOf(
    private val core: TaskSheetCore,
) : TaskSheetSubtasks {
    override suspend fun tickSubtask(subtaskId: String) {
        core.lock.withLock {
            val row =
                core.shown.value.sheet
                    ?.row ?: return
            val mark = SubtaskTicking.markFor(core.plan.value, core.now(), row, subtaskId) ?: return
            core.enqueue(mark)
            val asks = SubtaskTicking.asksDone(core.plan.value, mark)
            core.shown.update { state ->
                val sheet = state.sheet?.copy(subtasks = SubtaskTicking.ticksOf(core.plan.value, row))
                state.copy(sheet = sheet, askDone = asks && state.question == null)
            }
        }
    }

    override suspend fun answerDone(done: Boolean) {
        core.lock.withLock {
            if (!core.shown.value.askDone) return
            core.shown.update { it.copy(askDone = false) }
            val row =
                core.shown.value.sheet
                    ?.row ?: return
            if (done) core.send(NextTask.done(row), held = true)
        }
    }

    override fun refresh() {
        core.shown.update { state ->
            val sheet = state.sheet ?: return@update state
            state.copy(
                sheet = sheet.copy(subtasks = SubtaskTicking.ticksOf(core.plan.value, sheet.row)),
                question = state.question.takeIf { core.openTask() != null },
            )
        }
    }
}
