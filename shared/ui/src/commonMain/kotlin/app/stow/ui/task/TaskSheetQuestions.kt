package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.TaskDto
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock

/** What the task sheet asks before it changes the task at once (AC-37a). */
enum class SheetQuestion { DELETE, ANCHOR, UNANCHOR, MAKE_PRIVATE, MAKE_SHARED }

/** The task sheet's changes to the task itself (AC-37), each after a question (AC-37a). */
interface TaskSheetQuestions {
    /** Asks [question] about the open sheet's task; nothing without a sheet. */
    fun ask(question: SheetQuestion)

    /**
     * Yes: does what was asked, on the task as the plan has it now, and only Delete gets the Undo bar. Sends nothing
     * when the task is gone or already so; the question closes either way.
     */
    suspend fun confirmQuestion()

    /** The way back to the sheet; nothing is sent. */
    fun closeQuestion()
}

/** [TaskSheetQuestions] over the task sheet's [core]. */
internal class TaskSheetQuestionsOf(
    private val core: TaskSheetCore,
) : TaskSheetQuestions {
    override fun ask(question: SheetQuestion) {
        core.shown.update { if (it.sheet == null) it else it.copy(question = question, askDone = false) }
    }

    override suspend fun confirmQuestion() {
        core.lock.withLock {
            val question = core.shown.value.question ?: return
            val action = core.openTask()?.let { question.actionOn(it) }
            if (action == null) closeQuestion() else core.send(action, held = question == SheetQuestion.DELETE)
        }
    }

    override fun closeQuestion() {
        core.shown.update { it.copy(question = null) }
    }
}

/** What a yes sends for [task]; null when it is already so. */
private fun SheetQuestion.actionOn(task: TaskDto): Action? =
    when (this) {
        SheetQuestion.DELETE -> Action.DeleteTask("", task.id)
        SheetQuestion.ANCHOR -> Action.EditTask("", task.copy(anchored = true)).takeIf { !task.anchored }
        SheetQuestion.UNANCHOR -> Action.Unanchor("", task.id).takeIf { task.anchored }
        SheetQuestion.MAKE_PRIVATE -> Action.EditTask("", task.copy(private = true)).takeIf { !task.private }
        SheetQuestion.MAKE_SHARED -> Action.EditTask("", task.copy(private = false)).takeIf { task.private }
    }
