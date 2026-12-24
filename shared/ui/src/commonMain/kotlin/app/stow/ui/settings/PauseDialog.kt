package app.stow.ui.settings

import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.stow.ui.LocalDialogModifier
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_pick_cancel
import app.stow.ui.resources.task_form_pick_ok
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

private const val MILLIS_PER_DAY = 86_400_000L

/**
 * A date range picker for a pause in busy time (AC-41), and for the days of the helper's statistics (slice 005
 * AC-26). Only the first day is needed: without a last day the range is that one day. It opens with [start] chosen.
 * The picker's days are UTC midnights.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PauseDialog(
    onPick: (first: LocalDate, last: LocalDate) -> Unit,
    onCancel: () -> Unit,
    start: ClosedRange<LocalDate>? = null,
) {
    val picker =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = start?.let { it.start.toEpochDays() * MILLIS_PER_DAY },
            initialSelectedEndDateMillis = start?.let { it.endInclusive.toEpochDays() * MILLIS_PER_DAY },
        )
    val first = picker.selectedStartDateMillis?.let { LocalDate.fromEpochDays(it / MILLIS_PER_DAY) }
    val last = picker.selectedEndDateMillis?.let { LocalDate.fromEpochDays(it / MILLIS_PER_DAY) }
    DatePickerDialog(
        onDismissRequest = onCancel,
        modifier = LocalDialogModifier.current,
        confirmButton = {
            TextButton(onClick = { first?.let { onPick(it, last ?: it) } }, enabled = first != null) {
                Text(stringResource(Res.string.task_form_pick_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.task_form_pick_cancel)) }
        },
    ) {
        DateRangePicker(picker, Modifier.weight(1f))
    }
}
