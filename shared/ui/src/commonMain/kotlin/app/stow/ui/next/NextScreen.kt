package app.stow.ui.next

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stow.client.views.AnotherDayChoice
import app.stow.client.views.Next
import app.stow.client.views.TodayRow
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_anchor
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.img_calm
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_done_today
import app.stow.ui.resources.next_due_today
import app.stow.ui.resources.next_energy
import app.stow.ui.resources.next_nothing_more_today
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.next_then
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
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** How long the Undo bar shows (AC-39). */
val UNDO_HOLD = 5.seconds

/** The title in large text (Views "Next task view"); in sp, so it follows the phone's text size. */
private val TITLE_SIZE = 34.sp
private val TITLE_LINE = 40.sp

private const val MINUTES_PER_HOUR = 60
private const val SCRIM_ALPHA = 0.32f
private const val PICKER_START_HOUR = 12

private val hourMinute =
    LocalTime.Format {
        hour()
        char(':')
        minute()
    }

/** What the Next view reports; [NextFlow] does the work. */
interface NextActions {
    fun done()

    fun postpone()

    fun closePostpone()

    fun later(minutes: Int)

    fun pickTime(time: LocalTime)

    fun anotherDay()

    fun skip()

    fun undo()

    fun undoGone()
}

/**
 * The Next view (AC-22, AC-23, AC-24, AC-39): one task in large text with
 * Done and Udsæt, or "Nothing more today"; the Postpone sheet over it and the
 * Undo bar at the bottom, which calls [NextActions.undoGone] after [UNDO_HOLD].
 * Stateless; shows [state] and reports taps to [actions].
 */
@Composable
fun NextScreen(
    state: NextState,
    actions: NextActions,
) {
    Box(Modifier.fillMaxSize()) {
        state.next?.let { next ->
            val task = next.task
            if (task == null) NothingLeft(next) else TaskShown(next, task, actions)
        }
        state.undo?.let { offer -> UndoBar(offer, actions, Modifier.align(Alignment.BottomCenter)) }
        state.postpone?.let { sheet -> PostponeSheetView(sheet, state.problem, actions) }
    }
}

@Composable
private fun TaskShown(
    next: Next,
    row: TodayRow,
    actions: NextActions,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            row.title,
            Modifier.testTag(NextTags.TITLE).semantics { heading() },
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = TITLE_SIZE, lineHeight = TITLE_LINE),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                row.time?.format(hourMinute) ?: stringResource(Res.string.next_due_today),
                Modifier.testTag(NextTags.DUE),
                style = MaterialTheme.typography.titleLarge,
            )
            if (row.anchored) {
                Icon(
                    painterResource(Res.drawable.ic_anchor),
                    contentDescription = stringResource(Res.string.next_anchored),
                    modifier = Modifier.testTag(NextTags.ANCHOR),
                )
            }
        }
        if (next.details.energy) {
            Text(
                stringResource(Res.string.next_energy, row.energy),
                Modifier.testTag(NextTags.ENERGY),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        val then = next.then
        if (next.details.thenLine && then != null) {
            Text(
                stringResource(Res.string.next_then, then.title),
                Modifier.testTag(NextTags.THEN),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Button(onClick = actions::done, modifier = Modifier.fillMaxWidth().testTag(NextTags.DONE)) {
            Text(stringResource(Res.string.next_done))
        }
        OutlinedButton(onClick = actions::postpone, modifier = Modifier.fillMaxWidth().testTag(NextTags.POSTPONE)) {
            Text(stringResource(Res.string.next_postpone))
        }
    }
}

@Composable
private fun NothingLeft(next: Next) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // A decorative picture: the text below says it all.
        Image(painterResource(Res.drawable.img_calm), contentDescription = null, Modifier.testTag(NextTags.CALM_IMAGE))
        Text(
            stringResource(Res.string.next_nothing_more_today),
            Modifier.testTag(NextTags.NOTHING_LEFT),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        val count = next.doneCount
        if (next.details.doneCount && count != null) {
            Text(
                pluralStringResource(Res.plurals.next_done_today, count, count),
                Modifier.testTag(NextTags.DONE_COUNT),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun UndoBar(
    offer: UndoOffer,
    actions: NextActions,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(offer) {
        delay(UNDO_HOLD)
        actions.undoGone()
    }
    Surface(
        modifier.padding(16.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 4.dp,
    ) {
        TextButton(onClick = actions::undo, modifier = Modifier.testTag(NextTags.UNDO)) {
            Text(stringResource(Res.string.undo), color = MaterialTheme.colorScheme.inversePrimary)
        }
    }
}

@Composable
private fun PostponeSheetView(
    sheet: PostponeSheet,
    problem: NextProblem?,
    actions: NextActions,
) {
    var picking by remember(sheet) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        // The dimmed plan behind the sheet closes it, like a bottom sheet; the close button says so in words.
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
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
    actions: NextActions,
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
