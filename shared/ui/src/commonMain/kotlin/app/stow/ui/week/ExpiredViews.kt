package app.stow.ui.week

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.ExpiredReason
import app.stow.client.views.ExpiredReasonKind
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.resources.Res
import app.stow.ui.resources.expired_close
import app.stow.ui.resources.expired_date
import app.stow.ui.resources.expired_filter_last_week
import app.stow.ui.resources.expired_none_match
import app.stow.ui.resources.expired_replan
import app.stow.ui.resources.week_expired
import app.stow.ui.text.dayMonth
import app.stow.ui.text.filterWords
import app.stow.ui.text.plainWords
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The days before today the "Sidste 7 dage" filter keeps, so that with today it is 7 days. */
private const val LAST_WEEK_DAYS_BEFORE = 6

/** "Udløbet (n)" below the Waiting line, or below the days when nothing waits; a tap opens the list (AC-33). */
@Composable
internal fun ExpiredLine(
    count: Int,
    actions: ExpiredActions,
) {
    Text(
        pluralStringResource(Res.plurals.week_expired, count, count),
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(WeekTags.EXPIRED_LINE)
            .clickable(onClick = actions::openExpired)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.titleMedium,
    )
}

/**
 * The expired list (AC-33): filters by type, priority, reason and the last 7 days up to [today], then each
 * entry with why it is there and its date. Only an entry whose Done by passed offers "Planlæg igen"; the
 * server refuses to re-plan a cancelled one (spec question #116).
 */
@Composable
internal fun ExpiredListView(
    entries: List<ExpiredEntry>,
    filter: ExpiredFilter,
    today: LocalDate?,
    actions: ExpiredActions,
) {
    WeekSheet(onDismiss = actions::closeExpired) {
        Filters(filter, today, actions::filterExpired)
        Column(Modifier.testTag(WeekTags.EXPIRED_LIST), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (entries.isEmpty()) {
                Text(
                    stringResource(Res.string.expired_none_match),
                    Modifier.testTag(WeekTags.EXPIRED_NONE),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            entries.forEach { entry -> ExpiredItem(entry, actions) }
        }
        TextButton(
            onClick = actions::closeExpired,
            modifier = Modifier.fillMaxWidth().testTag(WeekTags.EXPIRED_CLOSE),
        ) {
            Text(stringResource(Res.string.expired_close))
        }
    }
}

@Composable
private fun Filters(
    filter: ExpiredFilter,
    today: LocalDate?,
    onFilter: (ExpiredFilter) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TaskType.entries.forEach { type ->
            FilterChoice(type.plainWords(), type in filter.types, WeekTags.filterType(type)) {
                onFilter(filter.copy(types = filter.types.toggled(type)))
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Priority.entries.forEach { priority ->
            FilterChoice(priority.plainWords(), priority in filter.priorities, WeekTags.filterPriority(priority)) {
                onFilter(filter.copy(priorities = filter.priorities.toggled(priority)))
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpiredReasonKind.entries.forEach { kind ->
            FilterChoice(kind.filterWords(), kind in filter.reasons, WeekTags.filterReason(kind)) {
                onFilter(filter.copy(reasons = filter.reasons.toggled(kind)))
            }
        }
        today?.let { day ->
            val on = filter.from != null || filter.to != null
            FilterChoice(Res.string.expired_filter_last_week, on, WeekTags.FILTER_LAST_WEEK) {
                val from = if (on) null else day.minus(LAST_WEEK_DAYS_BEFORE, DateTimeUnit.DAY)
                onFilter(filter.copy(from = from, to = null))
            }
        }
    }
}

/** One choice of a filter, on or off. */
@Composable
internal fun FilterChoice(
    words: StringResource,
    selected: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(stringResource(words)) },
        modifier = modifier.testTag(tag),
    )
}

/** This set without [value] when it has it, else with it. */
internal fun <T> Set<T>.toggled(value: T): Set<T> = if (value in this) this - value else this + value

@Composable
private fun ExpiredItem(
    entry: ExpiredEntry,
    actions: ExpiredActions,
) {
    val reason = entry.reason
    val nextDate = (reason as? ExpiredReason.NearNextRepeat)?.nextDate?.format(dayMonth).orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.testTag(WeekTags.expired(entry.occurrenceId)).semantics(mergeDescendants = true) {}) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(reason.kind.plainWords(), nextDate), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(Res.string.expired_date, entry.date.format(dayMonth)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (reason == ExpiredReason.DoneByPassed) {
            OutlinedButton(
                onClick = { actions.replan(entry) },
                modifier = Modifier.testTag(WeekTags.replan(entry.occurrenceId)),
            ) {
                Text(stringResource(Res.string.expired_replan))
            }
        }
    }
}
