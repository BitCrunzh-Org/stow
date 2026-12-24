package app.stow.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.BusyBlockDto
import app.stow.api.PauseDto
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.settings_busy_add_pause
import app.stow.ui.resources.settings_busy_cancel
import app.stow.ui.resources.settings_busy_pause
import app.stow.ui.resources.settings_busy_pause_remove
import app.stow.ui.resources.settings_busy_pauses
import app.stow.ui.resources.settings_busy_private
import app.stow.ui.resources.settings_busy_remove
import app.stow.ui.resources.settings_busy_rest
import app.stow.ui.resources.settings_busy_rest_less
import app.stow.ui.resources.settings_busy_rest_more
import app.stow.ui.resources.settings_busy_title
import app.stow.ui.resources.setup_end
import app.stow.ui.resources.setup_end_earlier
import app.stow.ui.resources.setup_end_later
import app.stow.ui.resources.setup_energy
import app.stow.ui.resources.setup_energy_less
import app.stow.ui.resources.setup_energy_more
import app.stow.ui.resources.setup_save
import app.stow.ui.resources.setup_start
import app.stow.ui.resources.setup_start_earlier
import app.stow.ui.resources.setup_start_later
import app.stow.ui.text.dayMonth
import app.stow.ui.text.dayName
import app.stow.ui.today.hourMinute
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.format
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The rest-after buttons move it by a quarter of an hour. */
private const val REST_STEP_MINUTES = 15

/**
 * The busy editor (AC-41, AC-50): title, Private, weekdays, hours, energy, rest after and pauses for a date
 * range. Every change is reported as the whole new draft; Save sends it, Cancel drops it, and Remove (only for
 * a block already saved) removes it. The Private switch is there unless [hasPrivate] is false, and [aboveSave] can
 * say more than the [problem].
 */
@Composable
internal fun BusyEditor(
    draft: BusyDraft,
    problem: PlanSettingsProblem?,
    actions: BusyTimeActions,
    hasPrivate: Boolean = true,
    aboveSave: @Composable () -> Unit = {},
) {
    val block = draft.block
    val change = actions::draft
    OutlinedTextField(
        value = block.title.orEmpty(),
        onValueChange = { change(block.copy(title = it)) },
        label = { Text(stringResource(Res.string.settings_busy_title)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag(SettingsTags.BUSY_TITLE),
    )
    if (hasPrivate) {
        SwitchRow(stringResource(Res.string.settings_busy_private), SettingsTags.BUSY_PRIVATE, block.private) {
            change(block.copy(private = it))
        }
    }
    BusyDays(block, change)
    BusyHours(block, change)
    BusyCost(block, change)
    Pauses(block, change)
    ProblemLine(problem)
    aboveSave()
    Button(onClick = actions::saveBusy, modifier = Modifier.fillMaxWidth().testTag(SettingsTags.BUSY_SAVE)) {
        Text(stringResource(Res.string.setup_save))
    }
    OutlinedButton(
        onClick = actions::cancelBusy,
        modifier = Modifier.fillMaxWidth().testTag(SettingsTags.BUSY_CANCEL),
    ) {
        Text(stringResource(Res.string.settings_busy_cancel))
    }
    draft.index?.let { index ->
        TextButton(
            onClick = { actions.removeBusy(index) },
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag(SettingsTags.BUSY_REMOVE),
        ) {
            Text(stringResource(Res.string.settings_busy_remove))
        }
    }
}

@Composable
private fun BusyDays(
    block: BusyBlockDto,
    change: (BusyBlockDto) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach { day ->
            val chosen = day in block.days
            FilterChip(
                selected = chosen,
                onClick = {
                    val days = if (chosen) block.days - day else block.days + day
                    change(block.copy(days = DayOfWeek.entries.filter { it in days }))
                },
                label = { Text(stringResource(day.dayName())) },
                modifier = Modifier.testTag(SettingsTags.busyDay(day)),
            )
        }
    }
}

@Composable
private fun BusyHours(
    block: BusyBlockDto,
    change: (BusyBlockDto) -> Unit,
) {
    val start = block.start
    val end = block.end
    Stepper(
        value = stringResource(Res.string.setup_start, start.format(hourMinute)),
        tag = SettingsTags.BUSY_START,
        less = Step(stringResource(Res.string.setup_start_earlier)) { change(block.copy(start = start.shifted(-1))) },
        more = Step(stringResource(Res.string.setup_start_later)) { change(block.copy(start = start.shifted(1))) },
    )
    Stepper(
        value = stringResource(Res.string.setup_end, end.format(hourMinute)),
        tag = SettingsTags.BUSY_END,
        less = Step(stringResource(Res.string.setup_end_earlier)) { change(block.copy(end = end.shifted(-1))) },
        more = Step(stringResource(Res.string.setup_end_later)) { change(block.copy(end = end.shifted(1))) },
    )
}

/** Energy and rest after; neither goes below zero. */
@Composable
private fun BusyCost(
    block: BusyBlockDto,
    change: (BusyBlockDto) -> Unit,
) {
    val energy = block.energy
    val rest = block.restAfterMinutes
    Stepper(
        value = stringResource(Res.string.setup_energy, energy),
        tag = SettingsTags.BUSY_ENERGY,
        less =
            Step(stringResource(Res.string.setup_energy_less)) {
                change(block.copy(energy = (energy - 1).coerceAtLeast(0)))
            },
        more = Step(stringResource(Res.string.setup_energy_more)) { change(block.copy(energy = energy + 1)) },
    )
    Stepper(
        value = stringResource(Res.string.settings_busy_rest, rest),
        tag = SettingsTags.BUSY_REST,
        less =
            Step(stringResource(Res.string.settings_busy_rest_less)) {
                change(block.copy(restAfterMinutes = (rest - REST_STEP_MINUTES).coerceAtLeast(0)))
            },
        more =
            Step(stringResource(Res.string.settings_busy_rest_more)) {
                change(block.copy(restAfterMinutes = rest + REST_STEP_MINUTES))
            },
    )
}

/** The pauses with a remove button each, and a button that picks a new pause's first and last day. */
@Composable
private fun Pauses(
    block: BusyBlockDto,
    change: (BusyBlockDto) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Heading(Res.string.settings_busy_pauses)
    block.pauses.forEachIndexed { index, pause ->
        val first = pause.first.format(dayMonth)
        val last = pause.last.format(dayMonth)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.settings_busy_pause, first, last),
                Modifier.weight(1f).testTag(SettingsTags.pause(index)),
            )
            IconButton(
                onClick = { change(block.copy(pauses = block.pauses.filterIndexed { i, _ -> i != index })) },
                modifier = Modifier.testTag(SettingsTags.pauseRemove(index)),
            ) {
                Icon(
                    painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.settings_busy_pause_remove, first, last),
                )
            }
        }
    }
    OutlinedButton(
        onClick = { picking = true },
        modifier = Modifier.fillMaxWidth().testTag(SettingsTags.BUSY_ADD_PAUSE),
    ) {
        Text(stringResource(Res.string.settings_busy_add_pause))
    }
    if (picking) {
        PauseDialog(
            onPick = { first, last ->
                picking = false
                change(block.copy(pauses = block.pauses + PauseDto(first, last)))
            },
            onCancel = { picking = false },
        )
    }
}
