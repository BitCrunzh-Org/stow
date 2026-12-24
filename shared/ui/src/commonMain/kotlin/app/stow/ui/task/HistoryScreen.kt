package app.stow.ui.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.ActorDto
import app.stow.client.views.HistoryRow
import app.stow.ui.resources.Res
import app.stow.ui.resources.history_by_helper
import app.stow.ui.resources.history_by_helper_name
import app.stow.ui.resources.history_by_planner
import app.stow.ui.resources.history_by_you
import app.stow.ui.resources.history_close
import app.stow.ui.resources.history_empty
import app.stow.ui.resources.undo
import app.stow.ui.text.moveWhereWords
import app.stow.ui.text.words
import org.jetbrains.compose.resources.stringResource

/**
 * A task's move history (AC-38): the task's title as a heading, then each move in the order given with its
 * old day, new day, why and who, and its own Undo. Stateless; shows [state] and reports taps to [actions].
 */
@Composable
fun HistoryScreen(
    state: HistoryState,
    actions: HistoryActions,
) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                state.title,
                Modifier.testTag(HistoryTags.TITLE).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            Column(Modifier.testTag(HistoryTags.LIST), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state.rows.isEmpty()) {
                    Text(
                        stringResource(Res.string.history_empty),
                        Modifier.testTag(HistoryTags.EMPTY),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                state.rows.forEach { row -> HistoryItem(row, actions) }
            }
            TextButton(onClick = actions::close, modifier = Modifier.fillMaxWidth().testTag(HistoryTags.CLOSE)) {
                Text(stringResource(Res.string.history_close))
            }
        }
    }
}

@Composable
private fun HistoryItem(
    row: HistoryRow,
    actions: HistoryActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.testTag(HistoryTags.row(row.moveId)).semantics(mergeDescendants = true) {}) {
            Text(moveWhereWords(row.fromDate, row.to), style = MaterialTheme.typography.titleMedium)
            Text(row.why.words(), style = MaterialTheme.typography.bodyMedium)
            Text(whoWords(row), style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedButton(onClick = { actions.undo(row) }, modifier = Modifier.testTag(HistoryTags.undo(row.moveId))) {
            Text(stringResource(Res.string.undo))
        }
    }
}

/** Who made the move; a helper by name when it is known (spec 005 AC-41). */
@Composable
private fun whoWords(row: HistoryRow): String {
    val helper = row.movedBy
    return when (row.actor) {
        ActorDto.PLANNER -> {
            stringResource(Res.string.history_by_planner)
        }

        ActorDto.USER -> {
            stringResource(Res.string.history_by_you)
        }

        ActorDto.HELPER -> {
            if (helper == null) {
                stringResource(Res.string.history_by_helper)
            } else {
                stringResource(Res.string.history_by_helper_name, helper)
            }
        }
    }
}
