package app.stow.ui.week

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.HandMove
import app.stow.client.views.WaitingEntry
import app.stow.ui.next.SCRIM_ALPHA
import app.stow.ui.resources.Res
import app.stow.ui.resources.waiting_close
import app.stow.ui.resources.waiting_let_go
import app.stow.ui.resources.waiting_place
import app.stow.ui.resources.waiting_since
import app.stow.ui.resources.week_ask_unanchor
import app.stow.ui.resources.week_cancel
import app.stow.ui.resources.week_unanchor_no
import app.stow.ui.resources.week_unanchor_yes
import app.stow.ui.text.dayName
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import org.jetbrains.compose.resources.stringResource

/** A date as day/month, such as 12/12. */
private val dayMonth =
    LocalDate.Format {
        day(Padding.NONE)
        char('/')
        monthNumber(Padding.NONE)
    }

/** A sheet at the bottom over the dimmed week; a tap on the dimmed week calls [onDismiss]. */
@Composable
private fun WeekSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                .clickable(onClick = onDismiss),
        )
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

/** The Anchored ask (AC-31): unanchor it first and move it, or leave it. */
@Composable
internal fun AskView(
    ask: HandMove.AskUnanchor,
    actions: DayChoiceActions,
) {
    WeekSheet(onDismiss = { actions.answerUnanchor(false) }) {
        Text(
            stringResource(Res.string.week_ask_unanchor, ask.title),
            Modifier.testTag(WeekTags.ASK),
            style = MaterialTheme.typography.titleMedium,
        )
        Button(
            onClick = { actions.answerUnanchor(true) },
            modifier = Modifier.fillMaxWidth().testTag(WeekTags.ASK_YES),
        ) {
            Text(stringResource(Res.string.week_unanchor_yes))
        }
        OutlinedButton(
            onClick = { actions.answerUnanchor(false) },
            modifier = Modifier.fillMaxWidth().testTag(WeekTags.ASK_NO),
        ) {
            Text(stringResource(Res.string.week_unanchor_no))
        }
    }
}

/** The day choice (AC-31 "Flyt til …", AC-32 "Sæt på en dag"): one button per day, by name. */
@Composable
internal fun DayChoiceView(
    choice: DayChoice,
    actions: DayChoiceActions,
) {
    val title =
        when (choice) {
            is DayChoice.Move -> choice.row.title
            is DayChoice.Place -> choice.entry.title
        }
    WeekSheet(onDismiss = actions::closeDayChoice) {
        Column(Modifier.testTag(WeekTags.DAY_CHOICE), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            choice.days.forEach { date ->
                OutlinedButton(
                    onClick = { actions.chooseDay(date) },
                    modifier = Modifier.fillMaxWidth().testTag(WeekTags.choose(date)),
                ) {
                    Text(stringResource(date.dayOfWeek.dayName()))
                }
            }
            TextButton(
                onClick = actions::closeDayChoice,
                modifier = Modifier.fillMaxWidth().testTag(WeekTags.DAY_CHOICE_CLOSE),
            ) {
                Text(stringResource(Res.string.week_cancel))
            }
        }
    }
}

/** The waiting list (AC-32): each task and since when it has waited; place it on a day or let it go. */
@Composable
internal fun WaitingListView(
    waiting: List<WaitingEntry>,
    actions: WeekActions,
) {
    WeekSheet(onDismiss = actions::closeWaiting) {
        Column(Modifier.testTag(WeekTags.WAITING_LIST), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            waiting.forEach { entry -> WaitingItem(entry, actions) }
        }
        TextButton(
            onClick = actions::closeWaiting,
            modifier = Modifier.fillMaxWidth().testTag(WeekTags.WAITING_CLOSE),
        ) {
            Text(stringResource(Res.string.waiting_close))
        }
    }
}

@Composable
private fun WaitingItem(
    entry: WaitingEntry,
    actions: WeekActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.testTag(WeekTags.waiting(entry.occurrenceId)).semantics(mergeDescendants = true) {}) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            entry.waitingSince?.let { since ->
                Text(
                    stringResource(Res.string.waiting_since, since.date.format(dayMonth)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { actions.placeChoice(entry) },
                modifier = Modifier.testTag(WeekTags.place(entry.occurrenceId)),
            ) {
                Text(stringResource(Res.string.waiting_place))
            }
            TextButton(
                onClick = { actions.letGo(entry) },
                modifier = Modifier.testTag(WeekTags.letGo(entry.occurrenceId)),
            ) {
                Text(stringResource(Res.string.waiting_let_go))
            }
        }
    }
}
