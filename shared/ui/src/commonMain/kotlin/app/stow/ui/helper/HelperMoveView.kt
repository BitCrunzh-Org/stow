package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperDayRoom
import app.stow.client.helper.HelperFullDay
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanView
import app.stow.client.helper.timeOfDay
import app.stow.domain.Now
import app.stow.domain.TimeMode
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_move
import app.stow.ui.resources.helper_move_anyway
import app.stow.ui.resources.helper_move_full
import app.stow.ui.resources.helper_move_full_private
import app.stow.ui.resources.helper_move_suggested
import app.stow.ui.resources.task_form_day_pick
import app.stow.ui.resources.task_form_time_pick
import app.stow.ui.resources.week_cancel
import app.stow.ui.resources.week_move_to
import app.stow.ui.task.DateDialog
import app.stow.ui.task.OverPage
import app.stow.ui.task.TimeDialog
import app.stow.ui.today.hourMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/** The day, and for a task with a time the time, to move [choice] to (slice 005 AC-31). */
@Composable
internal fun MoveSheet(
    choice: MoveChoice,
    moving: HelperMoving,
    plan: HelperPlan,
    now: Now,
    isWide: Boolean,
) {
    val task = choice.taskIn(plan, now) ?: choice.task
    val isMove = choice.isMove(now)
    val full = choice.day?.takeIf { isMove }?.let { HelperDayRoom.fullDay(plan, task, it) }
    OverPage(isWide, HelperTags.MOVE_DIALOG, moving::close) {
        Column {
            Text(task.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(Res.string.week_move_to), style = MaterialTheme.typography.bodyLarge)
        }
        MoveDays(choice.day, plan, now, moving::chooseDay)
        if (task.task.timeMode == TimeMode.FIXED_TIME) MoveTime(choice, task, moving)
        full?.let { FullDayNotice(it, moving::chooseDay) }
        SendProblem(moving.problem)
        if (isMove) {
            val confirm = Modifier.fillMaxWidth().testTag(HelperTags.MOVE_CONFIRM)
            // On a full day the suggested one is the main choice.
            if (full?.nextWithRoom != null) {
                OutlinedButton(onClick = moving::confirm, modifier = confirm) {
                    Text(stringResource(Res.string.helper_move_anyway))
                }
            } else {
                val words = if (full == null) Res.string.helper_move else Res.string.helper_move_anyway
                Button(onClick = moving::confirm, modifier = confirm) { Text(stringResource(words)) }
            }
        }
        OutlinedButton(onClick = moving::close, modifier = Modifier.fillMaxWidth().testTag(HelperTags.MOVE_CANCEL)) {
            Text(stringResource(Res.string.week_cancel))
        }
    }
}

/** The days of the plan with their load, and any later day by the date picker. */
@Composable
private fun MoveDays(
    chosen: LocalDate?,
    plan: HelperPlan,
    now: Now,
    onChoose: (LocalDate) -> Unit,
) {
    var isPicking by remember { mutableStateOf(false) }
    val days = remember(plan, now) { HelperPlanView.days(plan, now) }
    if (days.isNotEmpty()) DaysRow(days, chosen, Role.RadioButton, HelperTags::moveDay, onChoose)
    OutlinedButton(onClick = { isPicking = true }, modifier = Modifier.testTag(HelperTags.MOVE_OTHER_DAY)) {
        val other = chosen?.takeIf { day -> days.none { it.date == day } }
        Text(other?.let { dateWords(it) } ?: stringResource(Res.string.task_form_day_pick))
    }
    if (isPicking) {
        DateDialog(
            start = chosen,
            onPick = {
                isPicking = false
                onChoose(it)
            },
            onCancel = { isPicking = false },
            first = now.date,
        )
    }
}

@Composable
private fun MoveTime(
    choice: MoveChoice,
    task: HelperOpenedTask,
    moving: HelperMoving,
) {
    var isPicking by remember { mutableStateOf(false) }
    val time = choice.time ?: task.timeOfDay()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.task_form_time_pick), style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = { isPicking = true }, modifier = Modifier.testTag(HelperTags.MOVE_TIME)) {
            Text(time?.format(hourMinute).orEmpty())
        }
    }
    if (isPicking) {
        TimeDialog(
            start = time,
            onPick = {
                isPicking = false
                moving.chooseTime(it)
            },
            onCancel = { isPicking = false },
        )
    }
}

/** The day chosen is [full]: said calmly, with the next day that has room as the main choice. */
@Composable
private fun FullDayNotice(
    full: HelperFullDay,
    onChoose: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val words = if (full.partlyPrivate) Res.string.helper_move_full_private else Res.string.helper_move_full
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.secondaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(words),
                Modifier.testTag(HelperTags.MOVE_FULL).isReadOut(),
                style = MaterialTheme.typography.bodyLarge,
            )
            full.nextWithRoom?.let { day ->
                Button(
                    onClick = { onChoose(day) },
                    modifier = Modifier.fillMaxWidth().testTag(HelperTags.MOVE_SUGGESTED),
                ) {
                    Text(stringResource(Res.string.helper_move_suggested, dateWords(day)))
                }
            }
        }
    }
}
