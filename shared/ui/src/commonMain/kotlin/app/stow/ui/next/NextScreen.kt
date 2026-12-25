package app.stow.ui.next

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stow.api.NextDetailsDto
import app.stow.client.views.Next
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.LocalShownToHelper
import app.stow.ui.pictogram.TaskPicture
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.img_calm
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_done_today
import app.stow.ui.resources.next_due_today
import app.stow.ui.resources.next_energy
import app.stow.ui.resources.next_nothing_more_today
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.next_then
import app.stow.ui.scrollsForUser
import app.stow.ui.task.DoneQuestion
import app.stow.ui.task.SubtaskActions
import app.stow.ui.task.SubtaskList
import app.stow.ui.task.SubtaskTick
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The title in large text (Views "Next task view"); in sp, so it follows the phone's text size. */
private val TITLE_SIZE = 34.sp
private val TITLE_LINE = 40.sp

/** The task's picture above the title while "Vis ikoner" is on (AC-35 "Icons"). */
private val PICTURE_SIZE = 64.dp

private val hourMinute =
    LocalTime.Format {
        hour()
        char(':')
        minute()
    }

/** What the Next view reports; [NextFlow] does the work. */
interface NextActions :
    PostponeActions,
    SubtaskActions {
    fun done()

    fun postpone()

    fun undo()

    fun undoGone()
}

/**
 * The Next view (AC-22, AC-23, AC-24, AC-39): one task in large text with
 * Done and Udsæt (with its picture above the title while "Vis ikoner" is on,
 * AC-35), or "Nothing more today"; the Postpone sheet over it and the
 * Undo bar at the bottom, which calls [NextActions.undoGone] after [UNDO_HOLD]. The task's subtasks with
 * their ticks sit under the title, and "Er hele opgaven færdig?" goes over the view while asked (spec 006).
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
            if (task == null) {
                NothingLeft(next)
            } else {
                TaskShown(next, task, task.occurrenceId in state.marks, state.subtasks, actions)
            }
        }
        if (state.next?.task != null && state.askDone) {
            DoneQuestion(actions, Modifier.align(Alignment.BottomCenter).padding(16.dp))
        }
        state.undo?.let { offer ->
            UndoBar(offer, NextTags.UNDO, actions::undo, actions::undoGone, Modifier.align(Alignment.BottomCenter))
        }
        state.postpone?.let { sheet -> PostponeSheetView(sheet, state.problem, actions) }
    }
}

@Composable
private fun TaskShown(
    next: Next,
    row: TodayRow,
    moved: Boolean,
    subtasks: List<SubtaskTick>,
    actions: NextActions,
) {
    Column(
        Modifier.fillMaxSize().scrollsForUser().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        val catalogue = rememberPictograms(next.details.icons)
        if (next.details.icons) TaskPicture(row, PICTURE_SIZE, NextTags.PICTURE, catalogue)
        Text(
            row.title,
            Modifier.testTag(NextTags.TITLE).semantics { heading() },
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = TITLE_SIZE, lineHeight = TITLE_LINE),
        )
        // Each step with its tick under the title, so the user works through them here; no progress bar (AC-10).
        SubtaskList(subtasks, actions.takeUnless { LocalShownToHelper.current })
        DueLine(next.details, row, moved)
        val note = row.note?.takeIf { next.details.taskNote }
        note?.let { Text(it, Modifier.testTag(NextTags.NOTE), style = MaterialTheme.typography.bodyLarge) }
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
        if (!LocalShownToHelper.current) DoneAndPostpone(actions)
    }
}

@Composable
private fun DoneAndPostpone(actions: NextActions) {
    Button(onClick = actions::done, modifier = Modifier.fillMaxWidth().testTag(NextTags.DONE)) {
        Text(stringResource(Res.string.next_done))
    }
    OutlinedButton(onClick = actions::postpone, modifier = Modifier.fillMaxWidth().testTag(NextTags.POSTPONE)) {
        Text(stringResource(Res.string.next_postpone))
    }
}

/**
 * The task's time (or "I dag" for a task open for the day) and the marks that are on (AC-35): the time only
 * while Time is on, the priority mark on a High task, the anchor icon, and the moved mark while the planner
 * [moved] it.
 */
@Composable
private fun DueLine(
    details: NextDetailsDto,
    row: TodayRow,
    moved: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val due =
            when (val time = row.time) {
                null -> stringResource(Res.string.next_due_today)
                else -> time.takeIf { details.time }?.format(hourMinute)
            }
        due?.let { Text(it, Modifier.testTag(NextTags.DUE), style = MaterialTheme.typography.titleLarge) }
        if (details.priorityMark && row.priority == Priority.HIGH) PriorityMark(NextTags.PRIORITY)
        if (details.anchorIcon && row.anchored) AnchorIcon(Modifier.testTag(NextTags.ANCHOR))
        if (moved) MovedMarkBadge(Modifier.testTag(NextTags.MOVED_MARK))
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
