package app.stow.ui.helper

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperTaskActions
import app.stow.domain.Now
import app.stow.ui.task.TaskFormState

/** What lies over the page; one at a time. */
internal sealed interface HelperSheet {
    data class Changes(
        val form: TaskFormState,
    ) : HelperSheet

    data class Move(
        val choice: MoveChoice,
    ) : HelperSheet

    data class Ask(
        val question: TaskQuestion,
    ) : HelperSheet

    data object Push : HelperSheet

    data class Answer(
        val open: OpenAnswer,
    ) : HelperSheet

    data class Details(
        val task: HelperOpenedTask,
    ) : HelperSheet
}

/** The sheet to show, if any; [details] is the opened task. */
@Composable
internal fun openSheet(
    doing: HelperDoing,
    details: HelperOpenedTask?,
): HelperSheet? {
    val form by doing.changes.form.collectAsState()
    val choice = doing.moving.choice
    val question = doing.asking.question
    val answer = doing.handling.open
    return when {
        doing.changes.isOpen(form) -> HelperSheet.Changes(form)
        choice != null -> HelperSheet.Move(choice)
        question != null -> HelperSheet.Ask(question)
        doing.pushing.isOpen -> HelperSheet.Push
        answer != null -> HelperSheet.Answer(answer)
        else -> details?.let { HelperSheet.Details(it) }
    }
}

@Composable
internal fun OpenSheet(
    sheet: HelperSheet?,
    doing: HelperDoing,
    shown: HelperPlanState.Shown,
    now: Now,
    isWide: Boolean,
    onCloseTask: () -> Unit,
) {
    when (sheet) {
        null -> Unit
        is HelperSheet.Changes -> TaskChangesView(doing.changes, sheet.form, shown, isWide)
        is HelperSheet.Move -> MoveSheet(sheet.choice, doing.moving, shown.plan, now, isWide)
        is HelperSheet.Ask -> TaskQuestionSheet(sheet.question, doing.asking, isWide, onMarked = onCloseTask)
        HelperSheet.Push -> PushSheet(doing.pushing, isWide)
        is HelperSheet.Answer -> AnswerSheet(sheet.open, doing.handling, isWide)
        is HelperSheet.Details -> DetailsOf(sheet.task, shown, isWide, doing, onCloseTask)
    }
}

/** The opened task with its subtasks and buttons, and the undo of the moves that can be undone. */
@Composable
private fun DetailsOf(
    details: HelperOpenedTask,
    shown: HelperPlanState.Shown,
    isWide: Boolean,
    doing: HelperDoing,
    onClose: () -> Unit,
) {
    val connection = shown.connection
    val undoable = HelperTaskActions.undoable(shown.plan, details, connection)
    val focus = rememberTaskButtonFocus(doing)
    TaskDetails(
        details,
        connection.nickname.orEmpty(),
        isWide,
        onClose,
        buttons = { TaskButtons(details, connection, doing, focus, onMarked = onClose) },
        subtasks = { SubtasksOfTask(details, shown, doing.ticks) },
        undo = { move ->
            SendProblem(doing.moving.undoProblem(move.id))
            if (move.id in undoable) UndoMoveButton(details, move.id, doing.asking, focus)
        },
        deleteButton = { DeleteTaskButton(details, connection, doing.changes, focus) },
    )
}
