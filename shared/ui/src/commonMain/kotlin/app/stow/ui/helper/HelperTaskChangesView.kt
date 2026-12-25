package app.stow.ui.helper

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.client.helper.HelperPlanState
import app.stow.client.views.FormScope
import app.stow.client.views.formHelper
import app.stow.ui.next.SCRIM_ALPHA
import app.stow.ui.resources.Res
import app.stow.ui.resources.add_task
import app.stow.ui.resources.helper_form_ask_first
import app.stow.ui.task.SHEET_WIDTH
import app.stow.ui.task.TaskFormScreen
import app.stow.ui.task.TaskFormState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Adds a task (slice 005 AC-30); the focus comes back here when the form is closed (AC-44). */
@Composable
internal fun AddTaskButton(changes: HelperTaskChanges) {
    val form by changes.form.collectAsState()
    val isAdding = form.form?.scope == FormScope.ADD
    val focus = rememberReturningFocus(isAdding)
    ChangeButton(onClick = changes::openAdd, modifier = Modifier.focusRequester(focus).testTag(HelperTags.TASK_ADD)) {
        Text(stringResource(Res.string.add_task))
    }
}

/** Asks for the focus when what it opened [isOpen] no longer (AC-44). */
@Composable
internal fun rememberReturningFocus(isOpen: Boolean): FocusRequester {
    val focus = remember { FocusRequester() }
    var hasBeenOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isOpen) {
        if (hasBeenOpen && !isOpen) focus.requestFocus()
        hasBeenOpen = isOpen
    }
    return focus
}

/** Whether the [form] or the question before a task is deleted is open. */
internal fun HelperTaskChanges.isOpen(form: TaskFormState): Boolean = form != TaskFormState() || deletion != null

/** What is open of [changes]: the [form] or the question before a task is deleted. */
@Composable
internal fun TaskChangesView(
    changes: HelperTaskChanges,
    form: TaskFormState,
    shown: HelperPlanState.Shown,
    isWide: Boolean,
) {
    val deletion = changes.deletion
    if (deletion != null) {
        DeleteQuestion(
            title = deletion.title,
            repeats = deletion.repeats,
            problem = changes.problem,
            isWide = isWide,
            onDelete = { changes.send(listOf(Action.DeleteTask("", deletion.taskId))) },
            onCancel = changes::close,
        )
    } else {
        FormOverPage(isWide) {
            val look = changes.look.copy(inTheMiddle = isWide, helper = shown.plan.permissions.formHelper())
            TaskFormScreen(form, changes, look) {
                if (shown.plan.askFirst && form.form?.scope == FormScope.ADD) {
                    AskFirstLine(shown.connection.nickname.orEmpty())
                }
                SendProblem(changes.problem)
            }
        }
    }
}

/** Says before a new task is sent that it waits for the user to approve it (AC-13). */
@Composable
private fun AskFirstLine(nickname: String) {
    Text(
        stringResource(Res.string.helper_form_ask_first, nickname),
        Modifier.testTag(HelperTags.FORM_ASK_FIRST),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
internal fun SendProblem(problem: StringResource?) {
    problem?.let { Problem(it, tag = HelperTags.SEND_PROBLEM) }
}
