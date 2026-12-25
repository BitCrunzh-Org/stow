package app.stow.ui.week

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.week_back
import app.stow.ui.restOfScreen
import app.stow.ui.text.dayName
import app.stow.ui.today.PushScreenState
import app.stow.ui.today.TodayActions
import app.stow.ui.today.TodayScreen
import app.stow.ui.today.TodayState
import org.jetbrains.compose.resources.stringResource

/**
 * A day tapped in the Week view (AC-30): its name and the way back to the week ([onBack]) at the top, over
 * that day in the Today layout ([TodayScreen] with [state], [push] and [actions]), without the date and its arrows
 * (AC-40).
 */
@Composable
fun OpenDayScreen(
    state: TodayState,
    push: PushScreenState,
    actions: TodayActions,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.testTag(WeekTags.DAY_BACK)) {
                Text(stringResource(Res.string.week_back))
            }
            state.today?.let { today ->
                Text(
                    stringResource(today.day.dayOfWeek.dayName()),
                    Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                        .testTag(WeekTags.DAY_TITLE)
                        .semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
        Box(restOfScreen().fillMaxWidth()) { TodayScreen(state, push, actions, showsDate = false) }
    }
}
