package app.stow.ui.helper

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperTaskPlace
import app.stow.client.views.FormScope
import app.stow.domain.helper.HelperAction
import app.stow.ui.next.SCRIM_ALPHA
import app.stow.ui.resources.Res
import app.stow.ui.resources.add_task
import app.stow.ui.resources.checkin_let_go_no
import app.stow.ui.resources.checkin_let_go_question
import app.stow.ui.resources.checkin_let_go_yes
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.task.TaskFormScreen
import app.stow.ui.task.TaskFormState
import org.jetbrains.compose.resources.stringResource

/** Adds a task (slice 005 AC-30); the focus comes back here when the form is closed (AC-44). */
@Composable
internal fun AddTaskButton(
    form: TaskFormState,
    changes: HelperTaskChanges,
) {
    val isAdding = form.form?.scope == FormScope.ADD
    val focus = remember { FocusRequester() }
    var hasBeenOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isAdding) {
        if (hasBeenOpen && !isAdding) focus.requestFocus()
        hasBeenOpen = isAdding
    }
    Button(onClick = changes::openAdd, modifier = Modifier.focusRequester(focus).testTag(HelperTags.TASK_ADD)) {
        Text(stringResource(Res.string.add_task))
    }
}

/** Edit and Delete for the task in [details], each only when the helper may (AC-22). */
@Composable
internal fun TaskButtons(
    details: HelperOpenedTask,
    connection: HelperConnectionResponse,
    changes: HelperTaskChanges,
) {
    val task = details.task
    val mayEdit = HelperActions.allows(HelperAction.EDIT_TASK, connection, task)
    val mayDelete = HelperActions.allows(HelperAction.DELETE_TASK, connection, task)
    val edit = remember { FocusRequester() }
    val delete = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        val button = changes.returnsTo
        changes.returnsTo = null
        if (button == TaskButton.EDIT && mayEdit) edit.requestFocus()
        if (button == TaskButton.DELETE && mayDelete) delete.requestFocus()
    }
    if (!mayEdit && !mayDelete) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mayEdit) {
            val repeatDate = (details.place as? HelperTaskPlace.InPlan)?.row?.repeatDate
            OutlinedButton(
                onClick = { changes.openEdit(task, repeatDate) },
                modifier = Modifier.focusRequester(edit).testTag(HelperTags.TASK_EDIT),
            ) {
                Text(stringResource(Res.string.task_sheet_edit))
            }
        }
        if (mayDelete) {
            // The whole series goes, whatever it is called this one time.
            val title = if (task.repeat == RepeatRuleDto.None) details.title else task.title
            OutlinedButton(
                onClick = { changes.askToDelete(task.id, title) },
                modifier = Modifier.focusRequester(delete).testTag(HelperTags.TASK_DELETE),
            ) {
                Text(stringResource(Res.string.task_sheet_delete))
            }
        }
    }
}

/** Whether the [form] or the question before a task is deleted is open. */
internal fun HelperTaskChanges.isOpen(form: TaskFormState): Boolean = form != TaskFormState() || deletion != null

/** What is open of [changes]: the [form] or the question before a task is deleted. */
@Composable
internal fun TaskChangesView(
    changes: HelperTaskChanges,
    form: TaskFormState,
    isWide: Boolean,
) {
    val deletion = changes.deletion
    if (deletion != null) {
        DeleteQuestion(deletion, changes, isWide)
    } else {
        FormOverPage(isWide) {
            TaskFormScreen(form, changes, changes.look.copy(inTheMiddle = isWide)) { SendProblem(changes) }
        }
    }
}

/**
 * The form over the whole page, or as a sheet over the dimmed one when it [isWide]. A press beside it does not close
 * it, as what is typed would be gone.
 */
@Composable
private fun FormOverPage(
    isWide: Boolean,
    content: @Composable () -> Unit,
) {
    if (!isWide) {
        content()
        return
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
            .pointerInput(Unit) {},
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.padding(vertical = 24.dp).widthIn(max = SHEET_WIDTH)) { content() }
    }
}

@Composable
private fun DeleteQuestion(
    deletion: Deletion,
    changes: HelperTaskChanges,
    isWide: Boolean,
) {
    OverPage(isWide, HelperTags.DELETE_DIALOG, changes::close) {
        Text(
            stringResource(Res.string.checkin_let_go_question, deletion.title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        SendProblem(changes)
        Button(
            onClick = { changes.send(listOf(Action.DeleteTask("", deletion.taskId))) },
            modifier = Modifier.fillMaxWidth().testTag(HelperTags.DELETE_CONFIRM),
        ) {
            Text(stringResource(Res.string.checkin_let_go_yes))
        }
        OutlinedButton(onClick = changes::close, modifier = Modifier.fillMaxWidth().testTag(HelperTags.DELETE_CANCEL)) {
            Text(stringResource(Res.string.checkin_let_go_no))
        }
    }
}

@Composable
private fun SendProblem(changes: HelperTaskChanges) {
    changes.problem?.let { Problem(it, tag = HelperTags.SEND_PROBLEM) }
}
