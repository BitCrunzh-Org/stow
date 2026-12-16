package app.stow.ui.task

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stow.client.views.DayChip
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.domain.TaskType
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.ic_type_appointment
import app.stow.ui.resources.ic_type_birthday
import app.stow.ui.resources.ic_type_daily_care
import app.stow.ui.resources.ic_type_household
import app.stow.ui.resources.ic_type_other
import app.stow.ui.resources.task_form_add_time
import app.stow.ui.resources.task_form_clear_time
import app.stow.ui.resources.task_form_day_pick
import app.stow.ui.resources.task_form_day_picked
import app.stow.ui.resources.task_form_day_today
import app.stow.ui.resources.task_form_day_tomorrow
import app.stow.ui.resources.task_form_time_pick
import app.stow.ui.resources.task_form_title
import app.stow.ui.text.dayMonth
import app.stow.ui.text.dayName
import app.stow.ui.text.plainWords
import app.stow.ui.today.hourMinute
import kotlinx.datetime.format
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The title with the keyboard ready on a new task, and the titles used before that match it (AC-36). */
@Composable
internal fun TitleField(
    form: TaskForm,
    recentTitles: List<String>,
    actions: TaskFormActions,
) {
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value = form.title,
        onValueChange = actions::title,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(TaskFormTags.TITLE),
        label = { Text(stringResource(Res.string.task_form_title)) },
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
    )
    LaunchedEffect(form.taskId, form.scope) {
        if (form.scope == FormScope.ADD) focus.requestFocus()
    }
    if (recentTitles.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            recentTitles.forEach { title ->
                SuggestionChip(
                    onClick = { actions.pickTitle(title) },
                    label = { Text(title) },
                    modifier = Modifier.testTag(TaskFormTags.recent(title)),
                )
            }
        }
    }
}

/** Today, Tomorrow and Pick a day (AC-36); Pick a day opens a date picker and then shows the picked day. */
@Composable
internal fun DayChips(
    form: TaskForm,
    chosen: DayChip,
    actions: TaskFormActions,
) {
    var picking by remember { mutableStateOf(false) }
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayChipView(DayChip.TODAY, chosen, actions) { Text(stringResource(Res.string.task_form_day_today)) }
        DayChipView(DayChip.TOMORROW, chosen, actions) { Text(stringResource(Res.string.task_form_day_tomorrow)) }
        DayChipView(DayChip.PICK, chosen, { picking = true }) {
            val day = form.day
            if (chosen == DayChip.PICK && day != null) {
                val weekday = stringResource(day.dayOfWeek.dayName())
                Text(stringResource(Res.string.task_form_day_picked, weekday, day.format(dayMonth)))
            } else {
                Text(stringResource(Res.string.task_form_day_pick))
            }
        }
    }
    if (picking) {
        DateDialog(
            start = form.day,
            onPick = { date ->
                picking = false
                actions.dayChip(DayChip.PICK)
                actions.pickDay(date)
            },
            onCancel = { picking = false },
        )
    }
}

@Composable
private fun DayChipView(
    chip: DayChip,
    chosen: DayChip,
    actions: TaskFormActions,
    label: @Composable () -> Unit,
) = DayChipView(chip, chosen, { actions.dayChip(chip) }, label)

@Composable
private fun DayChipView(
    chip: DayChip,
    chosen: DayChip,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
) {
    FilterChip(
        selected = chip == chosen,
        onClick = onClick,
        label = label,
        modifier = Modifier.testTag(TaskFormTags.day(chip)),
    )
}

/** The five type icons in one row, each with its name (AC-36); a tap fills in the type's defaults. */
@Composable
internal fun TypeIcons(
    chosen: TaskType,
    actions: TaskFormActions,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TaskType.entries.forEach { type ->
            val selected = type == chosen
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) colors.secondaryContainer else Color.Transparent)
                    .testTag(TaskFormTags.type(type))
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { actions.type(type) })
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(type.icon()), contentDescription = null)
                Text(
                    stringResource(type.plainWords()),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun TaskType.icon(): DrawableResource =
    when (this) {
        TaskType.DAILY_CARE -> Res.drawable.ic_type_daily_care
        TaskType.APPOINTMENT -> Res.drawable.ic_type_appointment
        TaskType.HOUSEHOLD -> Res.drawable.ic_type_household
        TaskType.BIRTHDAY -> Res.drawable.ic_type_birthday
        TaskType.OTHER -> Res.drawable.ic_type_other
    }

/** "Add time", or the time with a time picker and a button that takes the time away again (AC-36). */
@Composable
internal fun TimeRow(
    form: TaskForm,
    timeShown: Boolean,
    actions: TaskFormActions,
) {
    var picking by remember { mutableStateOf(false) }
    if (!timeShown) {
        OutlinedButton(
            onClick = {
                actions.showTime()
                picking = true
            },
            modifier = Modifier.testTag(TaskFormTags.ADD_TIME),
        ) {
            Text(stringResource(Res.string.task_form_add_time))
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.testTag(TaskFormTags.TIME)) {
                Text(form.time?.format(hourMinute) ?: stringResource(Res.string.task_form_time_pick))
            }
            IconButton(onClick = { actions.time(null) }, modifier = Modifier.testTag(TaskFormTags.CLEAR_TIME)) {
                Icon(
                    painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.task_form_clear_time),
                )
            }
        }
    }
    if (picking) {
        TimeDialog(
            start = form.time,
            onPick = { time ->
                picking = false
                actions.time(time)
            },
            onCancel = { picking = false },
        )
    }
}
