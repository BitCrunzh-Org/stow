package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperTaskAction
import app.stow.client.helper.HelperTaskActions
import app.stow.client.helper.HelperTasksView
import app.stow.domain.helper.HelperAction
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_send_gone
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import org.jetbrains.compose.resources.StringResource

/** What the helper is asked about [task], as it was when they pressed the button. */
internal sealed interface TaskQuestion {
    val task: HelperOpenedTask

    data class Skip(
        override val task: HelperOpenedTask,
    ) : TaskQuestion

    data class UndoMove(
        override val task: HelperOpenedTask,
        val moveId: Long,
    ) : TaskQuestion
}

/**
 * The question before a task is skipped or a move of it undone (slice 005 AC-48); that before a delete is in
 * [HelperTaskChanges]. It stays open until it is answered, also when the task has left the plan or the helper may no
 * longer do it: then nothing is done, and [problem] says why.
 */
@Stable
internal class HelperAsking(
    private val page: PageNow,
    private val marks: HelperMarks,
    private val moving: HelperMoving,
) {
    var question by mutableStateOf<TaskQuestion?>(null)
        private set
    var problem by mutableStateOf<StringResource?>(null)
        private set

    /** The button that opened the question, until the focus is back on it (AC-44). */
    var returnsTo: TaskButton? = null

    fun ask(question: TaskQuestion) {
        problem = null
        returnsTo =
            when (question) {
                is TaskQuestion.Skip -> TaskButton.Skip
                is TaskQuestion.UndoMove -> TaskButton.UndoMove(question.moveId)
            }
        this.question = question
    }

    fun close() {
        question = null
        problem = null
    }

    /** Yes to the question; [onMarked] when the task will be skipped. */
    fun confirm(onMarked: () -> Unit) {
        val asked = question
        val shown = page.shown()
        if (asked == null || shown == null) return
        val task = HelperTasksView.opened(shown.plan, asked.task.task.id, asked.task.repeatDate, page.now())
        problem = if (task == null) Res.string.helper_send_gone else asked.problemWith(task, shown)
        if (task != null && problem == null) {
            // First, so that a refused undo is said at the move.
            close()
            when (asked) {
                is TaskQuestion.Skip -> {
                    marks.hold(task, isDone = false)
                    onMarked()
                }

                is TaskQuestion.UndoMove -> {
                    moving.undo(task, asked.moveId)
                }
            }
        }
    }
}

/** Why it cannot be done with [task], as it is in the plan [shown] now; null when it can. */
private fun TaskQuestion.problemWith(
    task: HelperOpenedTask,
    shown: HelperPlanState.Shown,
): StringResource? {
    val connection = shown.connection
    val (action, fits) =
        when (this) {
            is TaskQuestion.Skip -> {
                HelperAction.MARK_SKIPPED to (HelperTaskAction.SKIP in HelperTaskActions.allowed(task, connection))
            }

            is TaskQuestion.UndoMove -> {
                HelperAction.UNDO_MOVES to (moveId in HelperTaskActions.undoable(shown.plan, task, connection))
            }
        }
    return when {
        !HelperActions.allows(action, connection, task.task) -> Res.string.helper_send_not_allowed
        !fits -> Res.string.helper_send_refused
        else -> null
    }
}
