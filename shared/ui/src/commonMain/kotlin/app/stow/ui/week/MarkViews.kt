package app.stow.ui.week

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.MovedMark
import app.stow.ui.clickableForUser
import app.stow.ui.next.MovedMarkBadge
import app.stow.ui.resources.Res
import app.stow.ui.resources.moved_close
import app.stow.ui.resources.moved_from
import app.stow.ui.resources.undo
import app.stow.ui.text.dayMonth
import app.stow.ui.text.words
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/** The small mark on a task the planner moved, with a screen reader label; a tap opens it if [enabled] (AC-34). */
@Composable
internal fun MovedMarkIcon(
    occurrenceId: String,
    actions: MarkActions,
    enabled: Boolean,
) {
    MovedMarkBadge(
        Modifier
            .testTag(WeekTags.movedMark(occurrenceId))
            .clickableForUser(enabled) { actions.openMark(occurrenceId) },
    )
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
