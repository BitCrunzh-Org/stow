package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.resources.today_skip_earlier
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the helper can do with the task in [details], each only when they may and it fits the task (slice 005 AC-22);
 * [onMarked] after Done and Skip. The focus comes back to the button that opened something in the task's place (AC-44).
 */
@Composable
internal fun TaskButtons(
    details: HelperOpenedTask,
    connection: HelperConnectionResponse,
    doing: HelperDoing,
    onMarked: () -> Unit,
) {
    val task = details.task
    val changes = doing.changes
    val actions = HelperTaskActions.allowed(details, connection)
    val shown =
        TaskButton.entries.filter {
            when (it) {
                TaskButton.MOVE -> HelperTaskAction.MOVE in actions
                TaskButton.EDIT -> HelperActions.allows(HelperAction.EDIT_TASK, connection, task)
                TaskButton.DELETE -> HelperActions.allows(HelperAction.DELETE_TASK, connection, task)
            }
        }
    val focus = remember { TaskButton.entries.associateWith { FocusRequester() } }
    LaunchedEffect(Unit) {
        val button = doing.takeReturnsTo()
        if (button in shown) focus[button]?.requestFocus()
    }
    if (shown.isEmpty() && actions.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val opening = { button: TaskButton -> Modifier.focusRequester(focus.getValue(button)) }
        if (TaskButton.MOVE in shown) {
            TaskAction(Res.string.helper_move, HelperTags.TASK_MOVE, opening(TaskButton.MOVE)) {
                doing.moving.open(details)
            }
        }
        val mark = { isDone: Boolean ->
            doing.marks.hold(details, isDone)
            onMarked()
        }
        if (HelperTaskAction.DONE in actions) {
            TaskAction(Res.string.helper_status_done, HelperTags.TASK_DONE) { mark(true) }
        }
        if (HelperTaskAction.SKIP in actions) {
            TaskAction(Res.string.today_skip_earlier, HelperTags.TASK_SKIP) { mark(false) }
        }
        if (TaskButton.EDIT in shown) {
            val repeatDate = (details.place as? HelperTaskPlace.InPlan)?.row?.repeatDate
            TaskAction(Res.string.task_sheet_edit, HelperTags.TASK_EDIT, opening(TaskButton.EDIT)) {
                changes.openEdit(task, repeatDate)
            }
        }
        if (TaskButton.DELETE in shown) {
            // The whole series goes, whatever it is called this one time.
            val repeats = task.repeat != RepeatRuleDto.None
            TaskAction(Res.string.task_sheet_delete, HelperTags.TASK_DELETE, opening(TaskButton.DELETE)) {
                changes.askToDelete(task.id, if (repeats) task.title else details.title, repeats)
            }
        }
    }
}

@Composable
private fun TaskAction(
    words: StringResource,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick, modifier = modifier.testTag(tag)) { Text(stringResource(words)) }
}
