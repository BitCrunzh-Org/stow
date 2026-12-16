package app.stow.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_add
import app.stow.ui.resources.ic_remove
import app.stow.ui.resources.root_waiting
import app.stow.ui.resources.setup_day_limits_intro
import app.stow.ui.resources.setup_day_limits_title
import app.stow.ui.resources.setup_end
import app.stow.ui.resources.setup_end_earlier
import app.stow.ui.resources.setup_end_later
import app.stow.ui.resources.setup_energy
import app.stow.ui.resources.setup_energy_less
import app.stow.ui.resources.setup_energy_more
import app.stow.ui.resources.setup_next
import app.stow.ui.resources.setup_save
import app.stow.ui.resources.setup_school_or_work_hint
import app.stow.ui.resources.setup_school_or_work_question
import app.stow.ui.resources.setup_skip
import app.stow.ui.resources.setup_start
import app.stow.ui.resources.setup_start_earlier
import app.stow.ui.resources.setup_start_later
import app.stow.ui.resources.setup_tasks
import app.stow.ui.resources.setup_tasks_less
import app.stow.ui.resources.setup_tasks_more
import app.stow.ui.text.dayName
import app.stow.ui.text.plainWords
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration

/** The hour buttons move school or work by half an hour. */
private const val HOUR_STEP_MINUTES = 30
private const val MINUTES_PER_HOUR = 60
private const val LAST_MINUTE_OF_DAY = 23 * MINUTES_PER_HOUR + HOUR_STEP_MINUTES

private val hourMinute =
    LocalTime.Format {
        hour()
        char(':')
        minute()
    }

/** [time] moved by [steps] half hours, kept within the day. */
private fun shifted(
    time: LocalTime,
    steps: Int,
): LocalTime {
    val minutes =
        (time.hour * MINUTES_PER_HOUR + time.minute + steps * HOUR_STEP_MINUTES).coerceIn(0, LAST_MINUTE_OF_DAY)
    return LocalTime(minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
}

/**
 * The first-start setup screens (AC-11): the day limits, then the
 * school-or-work question, which can be skipped, then how tiring school or
 * work is and the rest after it. Stateless; [SetupFlow]
 * holds the answers.
 */
@Composable
fun SetupScreen(
    state: SetupState,
    onEnergy: (Int) -> Unit,
    onTasks: (Int) -> Unit,
    onNext: () -> Unit,
    onToggleDay: (DayOfWeek) -> Unit,
    onHours: (LocalTime, LocalTime) -> Unit,
    onBusyEnergy: (Int) -> Unit,
    onRestAfter: (Duration) -> Unit,
    onSkip: () -> Unit,
    onSave: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (state.step) {
            SetupStep.DAY_LIMITS -> DayLimitsStep(state, onEnergy, onTasks, onNext)
            SetupStep.SCHOOL_OR_WORK -> SchoolOrWorkStep(state, onToggleDay, onHours, onSkip, onSave)
            SetupStep.SCHOOL_OR_WORK_ENERGY -> SchoolOrWorkEnergyStep(state, onBusyEnergy, onRestAfter, onSave)
            SetupStep.DONE -> Body(Res.string.root_waiting)
        }
    }
}

@Composable
private fun ColumnScope.DayLimitsStep(
    state: SetupState,
    onEnergy: (Int) -> Unit,
    onTasks: (Int) -> Unit,
    onNext: () -> Unit,
) {
    Text(stringResource(Res.string.setup_day_limits_title), style = MaterialTheme.typography.headlineSmall)
    Body(Res.string.setup_day_limits_intro)
    Stepper(
        value = stringResource(Res.string.setup_energy, state.energy),
        valueTag = SetupTags.ENERGY_VALUE,
        less = Step(Res.string.setup_energy_less, SetupTags.ENERGY_LESS) { onEnergy(state.energy - 1) },
        more = Step(Res.string.setup_energy_more, SetupTags.ENERGY_MORE) { onEnergy(state.energy + 1) },
    )
    Stepper(
        value = pluralStringResource(Res.plurals.setup_tasks, state.tasks, state.tasks),
        valueTag = SetupTags.TASKS_VALUE,
        less = Step(Res.string.setup_tasks_less, SetupTags.TASKS_LESS) { onTasks(state.tasks - 1) },
        more = Step(Res.string.setup_tasks_more, SetupTags.TASKS_MORE) { onTasks(state.tasks + 1) },
    )
    Button(onClick = onNext, modifier = Modifier.fillMaxWidth().testTag(SetupTags.NEXT)) {
        Text(stringResource(Res.string.setup_next))
    }
}

@Composable
private fun ColumnScope.SchoolOrWorkStep(
    state: SetupState,
    onToggleDay: (DayOfWeek) -> Unit,
    onHours: (LocalTime, LocalTime) -> Unit,
    onSkip: () -> Unit,
    onSave: () -> Unit,
) {
    Text(
        stringResource(Res.string.setup_school_or_work_question),
        Modifier.testTag(SetupTags.QUESTION),
        style = MaterialTheme.typography.headlineSmall,
    )
    Body(Res.string.setup_school_or_work_hint)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach { day ->
            FilterChip(
                selected = day in state.days,
                onClick = { onToggleDay(day) },
                label = { Text(stringResource(day.dayName())) },
                modifier = Modifier.testTag(SetupTags.day(day)),
            )
        }
    }
    val start = state.start
    val end = state.end
    Stepper(
        value = stringResource(Res.string.setup_start, start.format(hourMinute)),
        valueTag = SetupTags.START_VALUE,
        less = Step(Res.string.setup_start_earlier, SetupTags.START_EARLIER) { onHours(shifted(start, -1), end) },
        more = Step(Res.string.setup_start_later, SetupTags.START_LATER) { onHours(shifted(start, 1), end) },
    )
    Stepper(
        value = stringResource(Res.string.setup_end, end.format(hourMinute)),
        valueTag = SetupTags.END_VALUE,
        less = Step(Res.string.setup_end_earlier, SetupTags.END_EARLIER) { onHours(start, shifted(end, -1)) },
        more = Step(Res.string.setup_end_later, SetupTags.END_LATER) { onHours(start, shifted(end, 1)) },
    )
    state.problem?.let { problem ->
        Text(
            stringResource(problem.plainWords()),
            Modifier.testTag(SetupTags.PROBLEM).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Button(onClick = onSave, modifier = Modifier.fillMaxWidth().testTag(SetupTags.SAVE)) {
        Text(stringResource(Res.string.setup_save))
    }
    OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth().testTag(SetupTags.SKIP)) {
        Text(stringResource(Res.string.setup_skip))
    }
}

/** One icon button of a [Stepper]: its screen reader [label], test [tag] and what it does. */
private class Step(
    val label: StringResource,
    val tag: String,
    val onClick: () -> Unit,
)

/** A value with a minus and a plus button, each labelled for screen readers (AC-43). */
@Composable
private fun Stepper(
    value: String,
    valueTag: String,
    less: Step,
    more: Step,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = less.onClick, modifier = Modifier.testTag(less.tag)) {
            Icon(painterResource(Res.drawable.ic_remove), contentDescription = stringResource(less.label))
        }
        Text(
            value,
            Modifier.weight(1f).testTag(valueTag),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = more.onClick, modifier = Modifier.testTag(more.tag)) {
            Icon(painterResource(Res.drawable.ic_add), contentDescription = stringResource(more.label))
        }
    }
}

@Composable
private fun Body(text: StringResource) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
}
