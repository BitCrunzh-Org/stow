package app.stow.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.BusyItem
import app.stow.client.views.TodayCalendar
import app.stow.client.views.TodayRow
import app.stow.ui.LocalShownToHelper
import app.stow.ui.clickableForUser
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_add_at
import app.stow.ui.resources.today_busy
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/** The width of the hour labels at the start of the timeline. */
private val GUTTER = 56.dp

/** How far a fixed-time task sits in from the start of a busy block it overlaps, so both show. */
private val TASK_INSET = 24.dp

/** The least height of a fixed-time task, so its title shows also for a short task. */
private val TASK_MIN_HEIGHT = 32.dp

/** How strongly the rest after busy time is shaded, against the busy block's grey. */
private const val REST_ALPHA = 0.5f

/**
 * The Today calendar (AC-26): the tasks open for the day in a strip at the top, then a timeline of the
 * waking hours with busy time as grey blocks, their rest shaded, the fixed-time tasks at their time and
 * empty slots that report [day] and their time to [actions] on a tap. Drawn in full, not lazily.
 */
@Composable
internal fun TodayCalendarView(
    day: LocalDate,
    calendar: TodayCalendar,
    actions: TodayActions,
) {
    Column(Modifier.fillMaxWidth().testTag(TodayTags.CALENDAR), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (calendar.openStrip.isNotEmpty()) OpenStrip(calendar.openStrip)
        Timeline(day, calendar, actions)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenStrip(rows: List<TodayRow>) {
    FlowRow(
        Modifier.fillMaxWidth().testTag(TodayTags.OPEN_STRIP).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEach { row ->
            Text(
                row.title,
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun Timeline(
    day: LocalDate,
    calendar: TodayCalendar,
    actions: TodayActions,
) {
    val scale = TimelineScale(calendar)
    Box(Modifier.fillMaxWidth().height(scale.height)) {
        for (minute in scale.start until scale.end step MINUTES_PER_HOUR) HourLabel(minute, scale)
        if (!LocalShownToHelper.current) {
            emptySlots(calendar, scale).forEach { EmptySlot(day, it, scale, actions) }
        }
        calendar.busy.forEach { BusyBlock(it, scale) }
        calendar.fixed.forEach { CalendarTask(it, scale, actions) }
    }
}

/** The hour at the start of the timeline; left out for a screen reader, which hears the time from each item. */
@Composable
private fun HourLabel(
    minute: Int,
    scale: TimelineScale,
) {
    Text(
        timeOf(minute).format(hourMinute),
        Modifier.offset(y = scale.topOf(minute)).width(GUTTER).clearAndSetSemantics {},
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EmptySlot(
    day: LocalDate,
    slot: Span,
    scale: TimelineScale,
    actions: TodayActions,
) {
    val time = timeOf(slot.from)
    val label = stringResource(Res.string.today_add_at, time.format(hourMinute))
    Box(
        Modifier
            .padding(start = GUTTER)
            .offset(y = scale.topOf(slot.from))
            .fillMaxWidth()
            .height(scale.heightOf(slot.to - slot.from))
            .testTag(TodayTags.slot(time))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
            .clickable { actions.addAt(day, time) }
            .semantics {
                contentDescription = label
                role = Role.Button
            },
    )
}

@Composable
private fun BusyBlock(
    block: BusyItem,
    scale: TimelineScale,
) {
    val colors = MaterialTheme.colorScheme
    scale.visible(block.restSpan())?.let { rest ->
        Box(
            Modifier
                .padding(start = GUTTER)
                .offset(y = scale.topOf(rest.from))
                .fillMaxWidth()
                .height(scale.heightOf(rest.to - rest.from))
                .testTag(TodayTags.rest(block.start))
                .background(colors.surfaceVariant.copy(alpha = REST_ALPHA)),
        )
    }
    scale.visible(block.span())?.let { busy ->
        Box(
            Modifier
                .padding(start = GUTTER)
                .offset(y = scale.topOf(busy.from))
                .fillMaxWidth()
                .height(scale.heightOf(busy.to - busy.from))
                .testTag(TodayTags.busy(block.start))
                .semantics(mergeDescendants = true) {}
                .background(colors.surfaceVariant)
                .padding(8.dp),
        ) {
            Text(block.title ?: stringResource(Res.string.today_busy), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A fixed-time task at its time; a tap opens the task sheet (AC-37). */
@Composable
private fun CalendarTask(
    row: TodayRow,
    scale: TimelineScale,
    actions: TodayActions,
) {
    val span = row.span() ?: return
    val shown = scale.visible(span)?.let { it.to - it.from } ?: 0
    val height = maxOf(scale.heightOf(shown), TASK_MIN_HEIGHT)
    val top = scale.topOf(span.from).coerceAtMost(scale.height - height).coerceAtLeast(0.dp)
    Row(
        Modifier
            .padding(start = GUTTER + TASK_INSET)
            .offset(y = top)
            .fillMaxWidth()
            .height(height)
            .testTag(TodayTags.calendarTask(row.occurrenceId))
            .semantics(mergeDescendants = true) {}
            .clip(RoundedCornerShape(8.dp))
            .clickableForUser { actions.openTask(row) }
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val color = MaterialTheme.colorScheme.onPrimaryContainer
        Text(timeOf(span.from).format(hourMinute), color = color, style = MaterialTheme.typography.labelMedium)
        Text(row.title, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}
