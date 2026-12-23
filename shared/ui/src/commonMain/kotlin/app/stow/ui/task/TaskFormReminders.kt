package app.stow.ui.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.domain.RemindBefore
import app.stow.domain.TimeMode
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.task_form_own_reminder
import app.stow.ui.resources.task_form_own_reminder_add
import app.stow.ui.resources.task_form_own_reminder_clear
import app.stow.ui.resources.task_form_remind
import app.stow.ui.resources.task_form_remind_at_time
import app.stow.ui.resources.task_form_remind_min_15
import app.stow.ui.resources.task_form_remind_min_30
import app.stow.ui.resources.task_form_remind_min_5
import app.stow.ui.resources.task_form_remind_min_60
import app.stow.ui.today.hourMinute
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The reminder fields under "More" (spec 004 AC-1, AC-2): "Påmindelse" for a task with a time, in ADD and
 * SERIES only ("Only this time" cannot change it), and the own reminder of a task open for the day, in every
 * scope. "Only this time" offers no remove button: an empty change there means "same as the series".
 */
@Composable
internal fun ReminderFields(
    form: TaskForm,
    change: (TaskForm) -> Unit,
) {
    when (form.timeMode) {
        TimeMode.FIXED_TIME -> {
            if (form.scope != FormScope.ONCE) {
                // The group reads as its heading; each choice stays its own control.
                Box(Modifier.testTag(TaskFormTags.REMIND_BEFORE).semantics(mergeDescendants = true) {}) {
                    Choices(
                        label = Res.string.task_form_remind,
                        tag = null,
                        options = RemindBefore.entries.associateWith { it.words() },
                        chosen = form.remindBefore,
                        optionTag = { TaskFormTags.remindBefore(it) },
                    ) { change(form.copy(remindBefore = it)) }
                }
            }
        }

        TimeMode.OPEN_FOR_DAY -> {
            OwnReminderRow(form, change)
        }
    }
}

/** The own reminder's time button, opening the time picker, and its remove button when it can be removed. */
@Composable
private fun OwnReminderRow(
    form: TaskForm,
    change: (TaskForm) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { picking = true }, modifier = Modifier.testTag(TaskFormTags.OWN_REMINDER)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.task_form_own_reminder), style = MaterialTheme.typography.labelMedium)
                Text(form.ownReminder?.format(hourMinute) ?: stringResource(Res.string.task_form_own_reminder_add))
            }
        }
        if (form.ownReminder != null && form.scope != FormScope.ONCE) {
            IconButton(
                onClick = { change(form.copy(ownReminder = null)) },
                modifier = Modifier.testTag(TaskFormTags.OWN_REMINDER_CLEAR),
            ) {
                Icon(
                    painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.task_form_own_reminder_clear),
                )
            }
        }
    }
    if (picking) {
        TimeDialog(
            start = form.ownReminder,
            onPick = { time ->
                picking = false
                change(form.copy(ownReminder = time))
            },
            onCancel = { picking = false },
        )
    }
}

/** The test tag of a "Påmindelse" choice (kept beside the field, as `TaskFormTags` is full). */
internal fun TaskFormTags.remindBefore(choice: RemindBefore) = "task-form-remind-before-${choice.name}"

private fun RemindBefore.words(): StringResource =
    when (this) {
        RemindBefore.AT_TIME -> Res.string.task_form_remind_at_time
        RemindBefore.MIN_5 -> Res.string.task_form_remind_min_5
        RemindBefore.MIN_15 -> Res.string.task_form_remind_min_15
        RemindBefore.MIN_30 -> Res.string.task_form_remind_min_30
        RemindBefore.MIN_60 -> Res.string.task_form_remind_min_60
    }
