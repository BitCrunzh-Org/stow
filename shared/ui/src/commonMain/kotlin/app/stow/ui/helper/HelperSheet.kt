package app.stow.ui.helper

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperTaskActions
import app.stow.domain.Now
import app.stow.ui.resources.Res
import app.stow.ui.resources.undo
import app.stow.ui.task.TaskFormState
import org.jetbrains.compose.resources.stringResource

/** What lies over the page; one at a time. */
internal sealed interface HelperSheet {
    data class Changes(
        val form: TaskFormState,
    ) : HelperSheet

    data class Move(
        val choice: MoveChoice,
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
    val answer = doing.handling.open
    return when {
        doing.changes.isOpen(form) -> HelperSheet.Changes(form)
        choice != null -> HelperSheet.Move(choice)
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
    TaskDetails(
        details,
        connection.nickname.orEmpty(),
        isWide,
        onClose,
        undo = { move ->
            SendProblem(doing.moving.undoProblem(move.id))
            if (move.id in undoable) {
                ChangeTextButton(
                    onClick = { doing.moving.undo(details, move.id) },
                    modifier = Modifier.testTag(HelperTags.undoMove(move.id)),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(stringResource(Res.string.undo))
                }
            }
        },
    ) {
        SubtasksOfTask(details, shown, doing.ticks)
        TaskButtons(details, connection, doing, onMarked = onClose)
    }
}
