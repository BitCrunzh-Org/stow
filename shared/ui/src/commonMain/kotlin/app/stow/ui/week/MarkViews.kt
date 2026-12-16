package app.stow.ui.week

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.MovedMark
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_moved
import app.stow.ui.resources.moved_close
import app.stow.ui.resources.moved_from
import app.stow.ui.resources.moved_mark
import app.stow.ui.resources.undo
import app.stow.ui.text.dayMonth
import app.stow.ui.text.words
import kotlinx.datetime.format
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The small mark on a task the planner moved, with its own screen reader label; a tap opens it (AC-34). */
@Composable
internal fun MovedMarkIcon(
    occurrenceId: String,
    actions: MarkActions,
) {
    val label = stringResource(Res.string.moved_mark)
    Box(
        Modifier
            .size(48.dp)
            .testTag(WeekTags.movedMark(occurrenceId))
            .clickable { actions.openMark(occurrenceId) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(Res.drawable.ic_moved), contentDescription = null, Modifier.size(18.dp))
    }
}

/** The open mark (AC-34): where the task came from and why, with Undo. */
@Composable
internal fun MarkView(
    mark: MovedMark,
    actions: MarkActions,
) {
    WeekSheet(onDismiss = actions::closeMark) {
        Column(
            Modifier.testTag(WeekTags.MARK_SHEET).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(Res.string.moved_from, mark.fromDate.format(dayMonth)),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(mark.why.words(), style = MaterialTheme.typography.bodyLarge)
        }
        Button(onClick = actions::undoMove, modifier = Modifier.fillMaxWidth().testTag(WeekTags.MARK_UNDO)) {
            Text(stringResource(Res.string.undo))
        }
        TextButton(onClick = actions::closeMark, modifier = Modifier.fillMaxWidth().testTag(WeekTags.MARK_CLOSE)) {
            Text(stringResource(Res.string.moved_close))
        }
    }
}
