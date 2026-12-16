package app.stow.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.setup_busy_energy_question
import app.stow.ui.resources.setup_energy
import app.stow.ui.resources.setup_rest_after_question
import app.stow.ui.resources.setup_rest_minutes
import app.stow.ui.resources.setup_rest_none
import app.stow.ui.resources.setup_save
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration

/**
 * The step after school-or-work days and hours (AC-11, OQ-17): how many energy
 * points it costs and how much rest is needed after it, both prefilled.
 */
@Composable
internal fun ColumnScope.SchoolOrWorkEnergyStep(
    state: SetupState,
    onBusyEnergy: (Int) -> Unit,
    onRestAfter: (Duration) -> Unit,
    onSave: () -> Unit,
) {
    Text(
        stringResource(Res.string.setup_busy_energy_question),
        Modifier.testTag(SetupTags.BUSY_ENERGY_QUESTION),
        style = MaterialTheme.typography.headlineSmall,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SCHOOL_OR_WORK_ENERGY_RANGE.forEach { points ->
            FilterChip(
                selected = points == state.busyEnergy,
                onClick = { onBusyEnergy(points) },
                label = { Text(stringResource(Res.string.setup_energy, points)) },
                modifier = Modifier.testTag(SetupTags.busyEnergy(points)),
            )
        }
    }
    Text(
        stringResource(Res.string.setup_rest_after_question),
        Modifier.testTag(SetupTags.REST_QUESTION),
        style = MaterialTheme.typography.titleMedium,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SCHOOL_OR_WORK_REST_CHOICES.forEach { rest ->
            FilterChip(
                selected = rest == state.restAfter,
                onClick = { onRestAfter(rest) },
                label = { Text(restText(rest)) },
                modifier = Modifier.testTag(SetupTags.rest(rest)),
            )
        }
    }
    Button(onClick = onSave, modifier = Modifier.fillMaxWidth().testTag(SetupTags.SAVE)) {
        Text(stringResource(Res.string.setup_save))
    }
}

@Composable
private fun restText(rest: Duration): String =
    if (rest == Duration.ZERO) {
        stringResource(Res.string.setup_rest_none)
    } else {
        stringResource(Res.string.setup_rest_minutes, rest.inWholeMinutes.toInt())
    }
