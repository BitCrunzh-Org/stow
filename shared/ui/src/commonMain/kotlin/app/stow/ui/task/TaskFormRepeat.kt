package app.stow.ui.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.dp
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.RepeatRuleDto
import app.stow.client.views.TaskForm
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.task_form_cancel_near
import app.stow.ui.resources.task_form_cancel_near_days
import app.stow.ui.resources.task_form_cancel_near_off
import app.stow.ui.resources.task_form_done_by
import app.stow.ui.resources.task_form_done_by_clear
import app.stow.ui.resources.task_form_done_by_none
import app.stow.ui.resources.task_form_every_n_days
import app.stow.ui.resources.task_form_repeat
import app.stow.ui.resources.task_form_repeat_daily
import app.stow.ui.resources.task_form_repeat_every_n_days
import app.stow.ui.resources.task_form_repeat_monthly
import app.stow.ui.resources.task_form_repeat_none
import app.stow.ui.resources.task_form_repeat_weekdays
import app.stow.ui.resources.task_form_repeat_yearly
import app.stow.ui.text.dayMonth
import app.stow.ui.text.dayName
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** "Every N days" starts at every other day until a number is typed. */
private const val FIRST_EVERY_N_DAYS = 2

/** "Cancel near next repeat" with its own number starts at the default of *Tasks* "Task fields". */
private const val FIRST_CANCEL_DAYS = 2
private const val MAX_DAYS = 366

/** Cancel near next repeat: follow the user's setting, never, or its own number of days. */
private enum class CancelKind { FOLLOW, OFF, DAYS }

/** Repeats, with the days it asks for, and "Cancel near next repeat" while the task repeats. */
@Composable
internal fun RepeatFields(
    form: TaskForm,
    change: (TaskForm) -> Unit,
    cancelNearFollow: StringResource,
) {
    val repeat = form.repeat
    Choices(
        label = Res.string.task_form_repeat,
        tag = TaskFormTags.REPEAT,
        options = RepeatKind.entries.associateWith { it.words() },
        chosen = repeat.kind(),
        optionTag = TaskFormTags::repeat,
    ) { change(form.copy(repeat = it.firstRule(form))) }
    if (repeat is RepeatRuleDto.Weekdays) {
        WeekdayChips(repeat.days) { change(form.copy(repeat = RepeatRuleDto.Weekdays(it))) }
    }
    if (repeat is RepeatRuleDto.EveryNDays) {
        NumberField(repeat.n, Res.string.task_form_every_n_days, null, 1..MAX_DAYS) {
            change(form.copy(repeat = RepeatRuleDto.EveryNDays(it)))
        }
    }
    if (repeat != RepeatRuleDto.None) CancelNearField(form, change, cancelNearFollow)
}

private fun RepeatRuleDto.kind(): RepeatKind =
    when (this) {
        RepeatRuleDto.None -> RepeatKind.NONE
        RepeatRuleDto.Daily -> RepeatKind.DAILY
        is RepeatRuleDto.Weekdays -> RepeatKind.WEEKDAYS
        is RepeatRuleDto.EveryNDays -> RepeatKind.EVERY_N_DAYS
        is RepeatRuleDto.MonthlyOnDay, RepeatRuleDto.MonthlyLastDay -> RepeatKind.MONTHLY
        RepeatRuleDto.Yearly -> RepeatKind.YEARLY
    }

/** The rule a tapped kind starts with: the task's own weekday or day of the month where it asks for days. */
private fun RepeatKind.firstRule(form: TaskForm): RepeatRuleDto =
    when (this) {
        RepeatKind.NONE -> RepeatRuleDto.None
        RepeatKind.DAILY -> RepeatRuleDto.Daily
        RepeatKind.WEEKDAYS -> RepeatRuleDto.Weekdays(listOf(form.day?.dayOfWeek ?: DayOfWeek.MONDAY))
        RepeatKind.EVERY_N_DAYS -> RepeatRuleDto.EveryNDays(FIRST_EVERY_N_DAYS)
        RepeatKind.MONTHLY -> RepeatRuleDto.MonthlyOnDay(form.day?.day ?: 1)
        RepeatKind.YEARLY -> RepeatRuleDto.Yearly
    }

private fun RepeatKind.words(): StringResource =
    when (this) {
        RepeatKind.NONE -> Res.string.task_form_repeat_none
        RepeatKind.DAILY -> Res.string.task_form_repeat_daily
        RepeatKind.WEEKDAYS -> Res.string.task_form_repeat_weekdays
        RepeatKind.EVERY_N_DAYS -> Res.string.task_form_repeat_every_n_days
        RepeatKind.MONTHLY -> Res.string.task_form_repeat_monthly
        RepeatKind.YEARLY -> Res.string.task_form_repeat_yearly
    }

/** The chosen weekdays; the last one cannot be taken away. */
@Composable
private fun WeekdayChips(
    days: List<DayOfWeek>,
    onDays: (List<DayOfWeek>) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach { day ->
            val chosen = day in days
            FilterChip(
                selected = chosen,
                onClick = {
                    val next = if (chosen) days - day else (days + day).sorted()
                    if (next.isNotEmpty()) onDays(next)
                },
                label = { Text(stringResource(day.dayName())) },
            )
        }
    }
}

@Composable
private fun CancelNearField(
    form: TaskForm,
    change: (TaskForm) -> Unit,
    follow: StringResource,
) {
    val cancel = form.cancelNearNextRepeat
    val kind =
        when (cancel) {
            CancelNearNextRepeatDto.FollowUser -> CancelKind.FOLLOW
            CancelNearNextRepeatDto.Off -> CancelKind.OFF
            is CancelNearNextRepeatDto.Days -> CancelKind.DAYS
        }
    Column(Modifier.testTag(TaskFormTags.CANCEL_NEAR_NEXT_REPEAT)) {
        val options = CancelKind.entries.associateWith { it.words(follow) }
        Choices(Res.string.task_form_cancel_near, null, options, kind) {
            val next =
                when (it) {
                    CancelKind.FOLLOW -> CancelNearNextRepeatDto.FollowUser
                    CancelKind.OFF -> CancelNearNextRepeatDto.Off
                    CancelKind.DAYS -> CancelNearNextRepeatDto.Days(FIRST_CANCEL_DAYS)
                }
            change(form.copy(cancelNearNextRepeat = next))
        }
        if (cancel is CancelNearNextRepeatDto.Days) {
            NumberField(cancel.n, Res.string.task_form_cancel_near_days, null, 0..MAX_DAYS) {
                change(form.copy(cancelNearNextRepeat = CancelNearNextRepeatDto.Days(it)))
            }
        }
    }
}

private fun CancelKind.words(follow: StringResource): StringResource =
    when (this) {
        CancelKind.FOLLOW -> follow
        CancelKind.OFF -> Res.string.task_form_cancel_near_off
        CancelKind.DAYS -> Res.string.task_form_cancel_near_days
    }

/** Done by: the last day the task may be moved to, picked in a date picker, or none. */
@Composable
internal fun DoneByField(
    form: TaskForm,
    change: (TaskForm) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.testTag(TaskFormTags.DONE_BY), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.task_form_done_by), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val doneBy = form.doneBy
            OutlinedButton(onClick = { picking = true }) {
                Text(doneBy?.format(dayMonth) ?: stringResource(Res.string.task_form_done_by_none))
            }
            if (doneBy != null) {
                IconButton(onClick = { change(form.copy(doneBy = null)) }) {
                    Icon(
                        painterResource(Res.drawable.ic_close),
                        contentDescription = stringResource(Res.string.task_form_done_by_clear),
                    )
                }
            }
        }
    }
    if (picking) {
        DateDialog(
            start = form.doneBy ?: form.day,
            onPick = {
                picking = false
                change(form.copy(doneBy = it))
            },
            onCancel = { picking = false },
        )
    }
}
