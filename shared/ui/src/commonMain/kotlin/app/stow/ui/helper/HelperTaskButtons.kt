package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperTaskAction
import app.stow.client.helper.HelperTaskActions
import app.stow.client.helper.HelperTaskPlace
import app.stow.domain.helper.HelperAction
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_move
import app.stow.ui.resources.helper_status_done
import app.stow.ui.resources.ic_delete
import app.stow.ui.resources.ic_done
import app.stow.ui.resources.ic_edit
import app.stow.ui.resources.ic_moved
import app.stow.ui.resources.ic_skip
import app.stow.ui.resources.ic_undo
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.resources.today_skip_earlier
import app.stow.ui.resources.undo
import app.stow.ui.task.IconAndWord
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

/** The buttons of an opened task that open something in its place. */
internal sealed interface TaskButton {
    data object Move : TaskButton

    data object Skip : TaskButton

    data object Edit : TaskButton

    data object Delete : TaskButton

    data class UndoMove(
        val moveId: Long,
    ) : TaskButton
}

/** Gives the focus back to the button that opened something in the task's place, if it is still shown (AC-44). */
internal class TaskButtonFocus {
    private val shown = mutableMapOf<TaskButton, FocusRequester>()

    /** For the [button], which is shown. */
    fun of(button: TaskButton): Modifier = Modifier.focusRequester(shown.getOrPut(button) { FocusRequester() })

    suspend fun giveTo(button: TaskButton) {
        shown[button]?.requestFocusInView()
    }
}

/** Asks for the focus in what has just opened, once it is laid out: before that it is not scrolled to. */
internal suspend fun FocusRequester.requestFocusInView() {
    withFrameNanos {}
    requestFocus()
}

/** For the buttons of the task that is opened now. */
@Composable
internal fun rememberTaskButtonFocus(doing: HelperDoing): TaskButtonFocus {
    val focus = remember { TaskButtonFocus() }
    LaunchedEffect(Unit) { doing.takeReturnsTo()?.let { focus.giveTo(it) } }
    return focus
}

/**
 * What the helper does most with the task in [details], each only when they may and it fits the task (slice 005 AC-22,
 * AC-48): Done, the main one, and below it Move, Skip and Edit. [onMarked] after Done.
 */
@Composable
internal fun TaskButtons(
    details: HelperOpenedTask,
    connection: HelperConnectionResponse,
    doing: HelperDoing,
    focus: TaskButtonFocus,
    onMarked: () -> Unit,
) {
    val actions = HelperTaskActions.allowed(details, connection)
    val mayEdit = HelperActions.allows(HelperAction.EDIT_TASK, connection, details.task)
    if (HelperTaskAction.DONE in actions) {
        ChangeButton(
            onClick = {
                doing.marks.hold(details, isDone = true)
                onMarked()
            },
            modifier = Modifier.fillMaxWidth().testTag(HelperTags.TASK_DONE),
        ) {
            IconAndWord(Res.drawable.ic_done, Res.string.helper_status_done, HelperTags.BUTTON_ICON)
        }
    }
    if (HelperTaskAction.MOVE !in actions && HelperTaskAction.SKIP !in actions && !mayEdit) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (HelperTaskAction.MOVE in actions) {
            val modifier = focus.of(TaskButton.Move).testTag(HelperTags.TASK_MOVE)
            TaskAction(Res.drawable.ic_moved, Res.string.helper_move, modifier) { doing.moving.open(details) }
        }
        if (HelperTaskAction.SKIP in actions) {
            val modifier = focus.of(TaskButton.Skip).testTag(HelperTags.TASK_SKIP)
            TaskAction(Res.drawable.ic_skip, Res.string.today_skip_earlier, modifier) {
                doing.asking.ask(TaskQuestion.Skip(details))
            }
        }
        if (mayEdit) {
            val repeatDate = (details.place as? HelperTaskPlace.InPlan)?.row?.repeatDate
            val modifier = focus.of(TaskButton.Edit).testTag(HelperTags.TASK_EDIT)
            TaskAction(Res.drawable.ic_edit, Res.string.task_sheet_edit, modifier) {
                doing.changes.openEdit(details.task, repeatDate)
            }
        }
    }
}

/** Delete, when the helper may: apart from the other buttons and in the error colour (AC-48). */
@Composable
internal fun DeleteTaskButton(
    details: HelperOpenedTask,
    connection: HelperConnectionResponse,
    changes: HelperTaskChanges,
    focus: TaskButtonFocus,
) {
    val task = details.task
    if (!HelperActions.allows(HelperAction.DELETE_TASK, connection, task)) return
    // The whole series goes, whatever it is called this one time.
    val repeats = task.repeat != RepeatRuleDto.None
    TaskAction(
        Res.drawable.ic_delete,
        Res.string.task_sheet_delete,
        focus.of(TaskButton.Delete).padding(top = 16.dp).testTag(HelperTags.TASK_DELETE),
        MaterialTheme.colorScheme.error,
    ) {
        changes.askToDelete(task.id, if (repeats) task.title else details.title, repeats)
    }
}

/** Undoes the move [moveId] of the task in [details], in its history. */
@Composable
internal fun UndoMoveButton(
    details: HelperOpenedTask,
    moveId: Long,
    asking: HelperAsking,
    focus: TaskButtonFocus,
) {
    ChangeTextButton(
        onClick = { asking.ask(TaskQuestion.UndoMove(details, moveId)) },
        modifier = focus.of(TaskButton.UndoMove(moveId)).testTag(HelperTags.undoMove(moveId)),
        contentPadding = PaddingValues(0.dp),
    ) {
        IconAndWord(Res.drawable.ic_undo, Res.string.undo, HelperTags.BUTTON_ICON)
    }
}

@Composable
private fun TaskAction(
    icon: DrawableResource,
    word: StringResource,
    modifier: Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    ChangeOutlinedButton(onClick, modifier, color) { IconAndWord(icon, word, HelperTags.BUTTON_ICON) }
}
