package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperStatistics
import app.stow.client.helper.HelperStatisticsView
import app.stow.client.helper.HelperTaskStatistics
import app.stow.domain.Now
import app.stow.planner.DoneOfPlanned
import app.stow.planner.StatsPeriod
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_area_statistics
import app.stow.ui.resources.helper_statistics_about
import app.stow.ui.resources.helper_statistics_count
import app.stow.ui.resources.helper_statistics_dates
import app.stow.ui.resources.helper_statistics_days
import app.stow.ui.resources.helper_statistics_last_30_days
import app.stow.ui.resources.helper_statistics_last_7_days
import app.stow.ui.resources.helper_statistics_moved
import app.stow.ui.resources.helper_statistics_none
import app.stow.ui.resources.helper_statistics_not_allowed
import app.stow.ui.resources.helper_statistics_overall
import app.stow.ui.resources.helper_statistics_types
import app.stow.ui.resources.helper_statistics_week
import app.stow.ui.resources.helper_statistics_weeks
import app.stow.ui.resources.helper_tasks_repeating
import app.stow.ui.settings.PauseDialog
import app.stow.ui.text.dayMonth
import app.stow.ui.text.plainWords
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Statistics area (slice 005 AC-26): done of planned in the chosen [period], overall, per week, per type and per
 * repeating task. Plain counts only. One line in its place while the helper may not see it (AC-20).
 */
@Composable
internal fun StatisticsPage(
    plan: HelperPlan,
    now: Now,
    period: StatsPeriod,
    onPeriod: (StatsPeriod) -> Unit,
) {
    val statistics = remember(plan, now, period) { HelperStatisticsView.statistics(plan, now, period) }
    if (statistics == null) {
        PageHeading(stringResource(Res.string.helper_area_statistics))
        Line(Res.string.helper_statistics_not_allowed, HelperTags.STATS_NOT_ALLOWED)
        return
    }
    Column {
        PageHeading(stringResource(Res.string.helper_area_statistics))
        Text(
            stringResource(Res.string.helper_statistics_about),
            Modifier.testTag(HelperTags.STATS_ABOUT),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Column {
        PeriodChoices(period, statistics.days, onPeriod)
        val first = statistics.days.start.format(dayMonth)
        val last = statistics.days.endInclusive.format(dayMonth)
        // Read out when it changes: the numbers further down change with it.
        Text(
            stringResource(Res.string.helper_statistics_days, first, last),
            Modifier.testTag(HelperTags.STATS_DAYS).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    if (statistics.overall.planned == 0) {
        Line(Res.string.helper_statistics_none, HelperTags.STATS_NONE)
    } else {
        Numbers(statistics)
    }
}

/** A line in place of the numbers. */
@Composable
private fun Line(
    words: StringResource,
    tag: String,
) {
    Text(
        stringResource(words),
        Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** The periods; the last opens a date range picker with the [days] shown now. */
@Composable
private fun PeriodChoices(
    period: StatsPeriod,
    days: ClosedRange<LocalDate>,
    onPeriod: (StatsPeriod) -> Unit,
) {
    var isPicking by remember { mutableStateOf(false) }
    val datesFocus = rememberReturningFocus(isPicking)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PeriodChoice(
            Res.string.helper_statistics_last_7_days,
            isChosen = period == StatsPeriod.Last7Days,
            Modifier.testTag(HelperTags.STATS_LAST_7),
        ) { onPeriod(StatsPeriod.Last7Days) }
        PeriodChoice(
            Res.string.helper_statistics_last_30_days,
            isChosen = period == StatsPeriod.Last30Days,
            Modifier.testTag(HelperTags.STATS_LAST_30),
        ) { onPeriod(StatsPeriod.Last30Days) }
        PeriodChoice(
            Res.string.helper_statistics_dates,
            isChosen = period is StatsPeriod.Chosen,
            Modifier.focusRequester(datesFocus).testTag(HelperTags.STATS_DATES),
        ) { isPicking = true }
    }
    if (isPicking) {
        PauseDialog(
            onPick = { first, last ->
                isPicking = false
                onPeriod(StatsPeriod.Chosen(first, last))
            },
            onCancel = { isPicking = false },
            start = days,
        )
    }
}

@Composable
private fun PeriodChoice(
    words: StringResource,
    isChosen: Boolean,
    modifier: Modifier,
    onChoose: () -> Unit,
) {
    FilterChip(
        selected = isChosen,
        onClick = onChoose,
        // Heavier too, so that the choice does not show by colour alone (AC-44).
        label = { Text(stringResource(words), fontWeight = if (isChosen) FontWeight.SemiBold else null) },
        modifier = modifier.semantics { role = Role.Tab },
    )
}

@Composable
private fun Numbers(statistics: HelperStatistics) {
    Panel(stringResource(Res.string.helper_statistics_overall), below = null) {
        Text(
            statistics.overall.words(),
            Modifier.testTag(HelperTags.STATS_OVERALL).padding(top = 4.dp),
            style = MaterialTheme.typography.headlineSmall,
        )
    }
    Panel(stringResource(Res.string.helper_statistics_weeks), below = null) {
        WithDividers(statistics.weeks, { it.monday }) { week ->
            CountRow(HelperTags.statsWeek(week.monday), week.count) {
                RowName(stringResource(Res.string.helper_statistics_week, week.monday.format(dayMonth)))
            }
        }
    }
    Panel(stringResource(Res.string.helper_statistics_types), below = null) {
        WithDividers(statistics.types, { it.type }) { entry ->
            CountRow(HelperTags.statsType(entry.type), entry.count) {
                TaskPicture(pictogram = null, entry.type, catalogue = null)
                RowName(stringResource(entry.type.plainWords()))
            }
        }
    }
    if (statistics.repeating.isNotEmpty()) RepeatingTasks(statistics.repeating)
}

@Composable
private fun RepeatingTasks(tasks: List<HelperTaskStatistics>) {
    val catalogue = rememberPictograms(wanted = true)
    Panel(stringResource(Res.string.helper_tasks_repeating), below = null) {
        WithDividers(tasks, { it.task.id }) { entry ->
            val moved = pluralStringResource(Res.plurals.helper_statistics_moved, entry.moves, entry.moves)
            CountRow(HelperTags.statsTask(entry.task.id), entry.count, moved) {
                TaskPicture(entry.task.pictogram, entry.task.type, catalogue)
                RowName(entry.task.title)
            }
        }
    }
}

/** What is counted, with its [count] at the end and [below] under that. A screen reader reads it as one (AC-44). */
@Composable
private fun CountRow(
    tag: String,
    count: DoneOfPlanned,
    below: String? = null,
    name: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 48.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        name()
        Column(horizontalAlignment = Alignment.End) {
            Text(count.words(), style = MaterialTheme.typography.bodyMedium)
            below?.let { QuietText(it) }
        }
    }
}

@Composable
private fun RowScope.RowName(words: String) {
    Text(words, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun DoneOfPlanned.words(): String = stringResource(Res.string.helper_statistics_count, done, planned)
