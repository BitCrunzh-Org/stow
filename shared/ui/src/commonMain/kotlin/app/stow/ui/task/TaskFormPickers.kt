package app.stow.ui.task

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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

private fun LocalDate.toPickerMillis() = toEpochDays() * MILLIS_PER_DAY

private fun dayOf(pickerMillis: Long) = LocalDate.fromEpochDays(pickerMillis / MILLIS_PER_DAY)

/** The days from [first] on; all days without one. */
@OptIn(ExperimentalMaterial3Api::class)
private class DaysFrom(
    private val first: LocalDate?,
) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long) = first == null || dayOf(utcTimeMillis) >= first

    override fun isSelectableYear(year: Int) = first == null || year >= first.year
}

/**
 * A date picker; [start] is the day it opens on, if any, and [first] the first day that can be chosen, if not all can.
 * The picker's days are UTC midnights.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateDialog(
    start: LocalDate?,
    onPick: (LocalDate) -> Unit,
    onCancel: () -> Unit,
    first: LocalDate? = null,
) {
    val picker =
        rememberDatePickerState(
            initialSelectedDateMillis = start?.toPickerMillis(),
            initialDisplayedMonthMillis = (start ?: first)?.toPickerMillis(),
            selectableDates = remember(first) { DaysFrom(first) },
        )
    DatePickerDialog(
        onDismissRequest = onCancel,
        modifier = LocalDialogModifier.current,
        confirmButton = {
            TextButton(
                onClick = { picker.selectedDateMillis?.let { onPick(dayOf(it)) } },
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
