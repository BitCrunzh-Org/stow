package app.stow.ui.task

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import app.stow.ui.LocalDialogModifier
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_pick_cancel
import app.stow.ui.resources.task_form_pick_ok
import app.stow.ui.resources.task_form_time_pick
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

private const val MILLIS_PER_DAY = 86_400_000L
private const val PICKER_START_HOUR = 12

/** A date picker; [start] is the day it opens on, if any. The picker's days are UTC midnights. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateDialog(
    start: LocalDate?,
    onPick: (LocalDate) -> Unit,
    onCancel: () -> Unit,
) {
    val picker = rememberDatePickerState(initialSelectedDateMillis = start?.let { it.toEpochDays() * MILLIS_PER_DAY })
    DatePickerDialog(
        onDismissRequest = onCancel,
        modifier = LocalDialogModifier.current,
        confirmButton = {
            TextButton(
                onClick = { picker.selectedDateMillis?.let { onPick(LocalDate.fromEpochDays(it / MILLIS_PER_DAY)) } },
            ) {
                Text(stringResource(Res.string.task_form_pick_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.task_form_pick_cancel)) }
        },
    ) {
        DatePicker(picker)
    }
}

/** A 24-hour time picker; [start] is the time it opens on, if any. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeDialog(
    start: LocalTime?,
    onPick: (LocalTime) -> Unit,
    onCancel: () -> Unit,
) {
    val picker =
        rememberTimePickerState(
            initialHour = start?.hour ?: PICKER_START_HOUR,
            initialMinute = start?.minute ?: 0,
            is24Hour = true,
        )
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = LocalDialogModifier.current,
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime(picker.hour, picker.minute)) }) {
                Text(stringResource(Res.string.task_form_pick_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.task_form_pick_cancel)) }
        },
        title = { Text(stringResource(Res.string.task_form_time_pick)) },
        text = { TimePicker(picker) },
    )
}
