package app.stow.ui.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.stow.api.SubtaskDto
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.domain.Subtask
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_add
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.task_form_subtask_new
import app.stow.ui.resources.task_form_subtask_remove
import app.stow.ui.resources.task_form_subtasks
import app.stow.ui.resources.task_form_subtasks_all_times
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The "Delopgaver" section under More (spec 006 AC-8): each subtask as a field to rename it with a remove
 * button, then the "Tilføj delopgave" field while the task has fewer than 20. On "Only this time" it says the
 * changes apply to the whole task ("Gælder alle gange").
 */
@Composable
internal fun SubtaskSection(
    form: TaskForm,
    newText: String,
    actions: TaskFormActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(Res.string.task_form_subtasks),
            Modifier.testTag(TaskFormTags.SUBTASKS).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
        )
        if (form.scope == FormScope.ONCE) {
            Text(
                stringResource(Res.string.task_form_subtasks_all_times),
                Modifier.testTag(TaskFormTags.SUBTASKS_ALL_TIMES),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        form.subtasks.forEach { SubtaskRow(it, actions) }
        if (form.subtasks.size < Subtask.MAX_PER_TASK) NewSubtaskRow(newText, actions)
    }
}

/** One subtask: its title to change in place, read by the screen reader by its title, and its remove button. */
@Composable
private fun SubtaskRow(
    subtask: SubtaskDto,
    actions: TaskFormActions,
) {
    // The typed text stays while it is not a title the form takes (blank or too long).
    var text by remember(subtask.id, subtask.title) { mutableStateOf(subtask.title) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                actions.renameSubtask(subtask.id, it)
            },
            modifier =
                Modifier
                    .weight(1f)
                    .testTag(TaskFormTags.subtask(subtask.id))
                    .semantics { contentDescription = subtask.title },
            singleLine = true,
        )
        IconButton(
            onClick = { actions.removeSubtask(subtask.id) },
            modifier = Modifier.testTag(TaskFormTags.subtaskRemove(subtask.id)),
        ) {
            Icon(
                painterResource(Res.drawable.ic_close),
                contentDescription = stringResource(Res.string.task_form_subtask_remove, subtask.title),
            )
        }
    }
}

/** The "Tilføj delopgave" field and its add button; the keyboard's done key adds too. */
@Composable
private fun NewSubtaskRow(
    newText: String,
    actions: TaskFormActions,
) {
    val words = stringResource(Res.string.task_form_subtask_new)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = newText,
            onValueChange = actions::newSubtaskText,
            modifier = Modifier.weight(1f).testTag(TaskFormTags.SUBTASK_NEW),
            label = { Text(words) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { actions.addSubtask() }),
        )
        IconButton(
            onClick = actions::addSubtask,
            enabled = newText.isNotBlank(),
            modifier = Modifier.testTag(TaskFormTags.SUBTASK_ADD),
        ) {
            Icon(painterResource(Res.drawable.ic_add), contentDescription = words)
        }
    }
}
