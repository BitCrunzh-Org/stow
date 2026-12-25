package app.stow.ui.task

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.stow.client.views.SubtaskProgress
import app.stow.ui.resources.Res
import app.stow.ui.resources.subtask_done_not_yet
import app.stow.ui.resources.subtask_done_question
import app.stow.ui.resources.subtask_done_yes
import app.stow.ui.resources.subtask_progress
import app.stow.ui.resources.subtask_state_done
import app.stow.ui.resources.subtask_state_not_done
import org.jetbrains.compose.resources.stringResource

/** The round tick's size, inside a touch target of at least 48 dp. */
private val TICK_SIZE = 24.dp

/** The check mark in a ticked round tick, as shares of the tick's width and height: start, bottom, end. */
private const val CHECK_START_X = 0.28f
private const val CHECK_START_Y = 0.52f
private const val CHECK_BOTTOM_X = 0.44f
private const val CHECK_BOTTOM_Y = 0.68f
private const val CHECK_END_X = 0.74f
private const val CHECK_END_Y = 0.36f

/** The thin progress bar under a title in Today and Week (spec 006 AC-12). */
private val BAR_HEIGHT = 4.dp

/**
 * The subtasks under a task's title in the task sheet and in Next (spec 006 AC-9, AC-10): one round tick per
 * subtask in order, each read as its title with "færdig" or "ikke færdig" (AC-14); a tap reports
 * [SubtaskActions.tickSubtask]. Not drawn for a task without subtasks.
 *
 * Turned off, the ticks are there but cannot be pressed. Without [actions] there are none to press: each subtask is one
 * item with its state in words (spec 005 AC-47).
 */
@Composable
fun SubtaskList(
    ticks: List<SubtaskTick>,
    actions: SubtaskActions?,
    enabled: Boolean = true,
) {
    if (ticks.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag(SubtaskTags.LIST)) {
        ticks.forEach { tick -> if (actions == null) SeenSubtaskRow(tick) else SubtaskRow(tick, actions, enabled) }
    }
}

@Composable
private fun SubtaskRow(
    tick: SubtaskTick,
    actions: SubtaskActions,
    enabled: Boolean,
) {
    val state = tick.stateWords()
    TickRow(
        tick,
        Modifier
            .toggleable(tick.done, enabled, Role.Checkbox) { actions.tickSubtask(tick.id) }
            .semantics { stateDescription = state },
    ) {
        Text(tick.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}

/** A subtask that cannot be ticked: its title and below it its state, read as one item. */
@Composable
private fun SeenSubtaskRow(tick: SubtaskTick) {
    TickRow(tick, Modifier.semantics(mergeDescendants = true) {}) {
        Column(Modifier.weight(1f)) {
            Text(tick.title, style = MaterialTheme.typography.bodyLarge)
            Text(
                tick.stateWords(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SubtaskTick.stateWords(): String =
    stringResource(if (done) Res.string.subtask_state_done else Res.string.subtask_state_not_done)

/** The round tick of [tick] with [words] beside it. */
@Composable
private fun TickRow(
    tick: SubtaskTick,
    modifier: Modifier,
    words: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(SubtaskTags.tick(tick.id))
            .then(modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RoundTick(tick.done)
        words()
    }
}

/** A circle, filled with a check mark while [done]. */
@Composable
internal fun RoundTick(done: Boolean) {
    val colors = MaterialTheme.colorScheme
    val look =
        if (done) {
            Modifier.background(colors.primary, CircleShape)
        } else {
            Modifier.border(2.dp, colors.outline, CircleShape)
        }
    Box(Modifier.size(TICK_SIZE).then(look)) {
        if (done) {
            Canvas(Modifier.size(TICK_SIZE)) {
                val check =
                    Path().apply {
                        moveTo(size.width * CHECK_START_X, size.height * CHECK_START_Y)
                        lineTo(size.width * CHECK_BOTTOM_X, size.height * CHECK_BOTTOM_Y)
                        lineTo(size.width * CHECK_END_X, size.height * CHECK_END_Y)
                    }
                drawPath(check, colors.onPrimary, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}

/**
 * "Er hele opgaven færdig?" with "Ja, færdig" and "Ikke endnu" (spec 006 AC-11); the answer goes to
 * [SubtaskActions.answerDone].
 */
@Composable
fun DoneQuestion(
    actions: SubtaskActions,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(Res.string.subtask_done_question),
                Modifier.testTag(SubtaskTags.DONE_QUESTION).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleLarge,
            )
            Button(onClick = { actions.answerDone(true) }, Modifier.fillMaxWidth().testTag(SubtaskTags.DONE_YES)) {
                Text(stringResource(Res.string.subtask_done_yes))
            }
            OutlinedButton(
                onClick = { actions.answerDone(false) },
                modifier = Modifier.fillMaxWidth().testTag(SubtaskTags.DONE_NOT_YET),
            ) {
                Text(stringResource(Res.string.subtask_done_not_yet))
            }
        }
    }
}

/**
 * The thin bar under a task's title in Today and Week (spec 006 AC-12), filled by the share of ticked subtasks
 * and read as "2 af 5 delopgaver færdige" (AC-14).
 */
@Composable
fun SubtaskProgressBar(
    occurrenceId: String,
    progress: SubtaskProgress,
) {
    val label = stringResource(Res.string.subtask_progress, progress.done, progress.total)
    LinearProgressIndicator(
        progress = { progress.fraction },
        modifier =
            Modifier
                .padding(top = 4.dp)
                .fillMaxWidth()
                .height(BAR_HEIGHT)
                .testTag(SubtaskTags.progress(occurrenceId))
                .semantics { contentDescription = label },
        // AC-12: a plain thin bar, without Material 3's stop-indicator dot at the right end.
        strokeCap = StrokeCap.Butt,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}
