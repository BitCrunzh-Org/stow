package app.stow.ui.next

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.AnotherDayChoice
import app.stow.ui.LocalDialogModifier
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.postpone_another_day
import app.stow.ui.resources.postpone_close
import app.stow.ui.resources.postpone_in_hours
import app.stow.ui.resources.postpone_in_minutes
import app.stow.ui.resources.postpone_later_today
import app.stow.ui.resources.postpone_pick_time
import app.stow.ui.resources.postpone_pick_time_cancel
import app.stow.ui.resources.postpone_pick_time_ok
import app.stow.ui.resources.postpone_skip
import app.stow.ui.resources.postpone_skip_today
import app.stow.ui.resources.postpone_time_passed
import app.stow.ui.resources.undo
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** How long the Undo bar shows (AC-39). */
val UNDO_HOLD = 5.seconds

private const val MINUTES_PER_HOUR = 60
internal const val SCRIM_ALPHA = 0.32f
private const val PICKER_START_HOUR = 12

/** What the Postpone sheet reports (AC-24); [Postponer] holds the rules. */
interface PostponeActions {
    fun closePostpone()

    fun later(minutes: Int)

    fun pickTime(time: LocalTime)

    fun anotherDay()

    fun skip()
}

/**
 * The Undo bar (AC-39) for [offer], tagged [tag]: a tap calls [onUndo], and
 * after [UNDO_HOLD] it calls [onGone].
 */
@Composable
fun UndoBar(
    offer: UndoOffer,
    tag: String,
    onUndo: () -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(offer) {
        delay(UNDO_HOLD)
        onGone()
    }
    Surface(
        modifier.padding(16.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 4.dp,
    ) {
        TextButton(onClick = onUndo, modifier = Modifier.testTag(tag)) {
            Text(stringResource(Res.string.undo), color = MaterialTheme.colorScheme.inversePrimary)
        }
    }
}

/**
 * The Postpone sheet (AC-24) over a view, shared by Next and Today: the
 * dimmed view behind it and its close button close it; a refused picked
 * time shows [problem].
 */
@Composable
fun PostponeSheetView(
    sheet: PostponeSheet,
    problem: NextProblem?,
    actions: PostponeActions,
) {
    var picking by remember(sheet) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        // The dimmed plan behind the sheet closes it, like a bottom sheet; the close button says so in words.
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                // Hidden from screen readers: the sheet's own close control says the same in words.
                .clearAndSetSemantics {}
                .clickable(onClick = actions::closePostpone),
        )
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sheet.row.title,
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    IconButton(onClick = actions::closePostpone) {
                        Icon(
                            painterResource(Res.drawable.ic_close),
                            contentDescription = stringResource(Res.string.postpone_close),
                        )
                    }
                }
                SheetChoices(sheet, problem, actions) { picking = true }
            }
        }
    }
    if (picking) {
        TimeDialog(
            start = sheet.row.time,
            onPick = { time ->
                picking = false
                actions.pickTime(time)
            },
            onCancel = { picking = false },
        )
    }
}

@Composable
private fun SheetChoices(
    sheet: PostponeSheet,
    problem: NextProblem?,
    actions: PostponeActions,
    onPickTime: () -> Unit,
) {
    Text(stringResource(Res.string.postpone_later_today), style = MaterialTheme.typography.titleMedium)
    sheet.choices.laterMinutes.forEach { minutes ->
        SheetButton(laterLabel(minutes), NextTags.later(minutes)) { actions.later(minutes) }
    }
    if (sheet.choices.pickATime) {
        SheetButton(stringResource(Res.string.postpone_pick_time), NextTags.PICK_TIME, onPickTime)
    }
    if (problem == NextProblem.TIME_PASSED) {
        Text(
            stringResource(Res.string.postpone_time_passed),
            Modifier.testTag(NextTags.PROBLEM).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
        )
    }
    sheet.choices.anotherDay?.let { choice ->
        val label =
            when (choice) {
                AnotherDayChoice.ANOTHER_DAY -> Res.string.postpone_another_day
                AnotherDayChoice.SKIP_TODAY -> Res.string.postpone_skip_today
            }
        SheetButton(stringResource(label), NextTags.ANOTHER_DAY, actions::anotherDay)
    }
    SheetButton(stringResource(Res.string.postpone_skip), NextTags.SKIP, actions::skip)
}

@Composable
private fun laterLabel(minutes: Int): String =
    if (minutes % MINUTES_PER_HOUR == 0) {
        val hours = minutes / MINUTES_PER_HOUR
        pluralStringResource(Res.plurals.postpone_in_hours, hours, hours)
    } else {
        stringResource(Res.string.postpone_in_minutes, minutes)
    }

@Composable
private fun SheetButton(
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Text(label)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(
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
                Text(stringResource(Res.string.postpone_pick_time_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.postpone_pick_time_cancel)) }
        },
        title = { Text(stringResource(Res.string.postpone_pick_time)) },
        text = { TimePicker(picker) },
    )
}
