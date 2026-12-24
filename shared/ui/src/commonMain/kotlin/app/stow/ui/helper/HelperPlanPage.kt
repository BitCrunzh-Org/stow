package app.stow.ui.helper

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperPlanDay
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperPlanView
import app.stow.client.helper.HelperTaskRow
import app.stow.client.helper.HelperTaskStatus
import app.stow.client.views.BusyItem
import app.stow.domain.Now
import app.stow.ui.next.AnchorIcon
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.icon
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_busy_titled
import app.stow.ui.resources.helper_day_empty
import app.stow.ui.resources.helper_no_plan_yet
import app.stow.ui.resources.helper_plan_of
import app.stow.ui.resources.helper_plan_of_s
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.ic_moved
import app.stow.ui.resources.next_due_today
import app.stow.ui.resources.task_form_preferred_any
import app.stow.ui.resources.week_busy_range
import app.stow.ui.text.dayMonth
import app.stow.ui.text.dayName
import app.stow.ui.today.BusyAmongRows
import app.stow.ui.today.hourMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The endings after which Danish writes the genitive with an apostrophe alone. */
private const val S_SOUNDS = "sxz"

/**
 * The Plan area (slice 005 AC-24): the load of every day up to the look-ahead limit, then the tasks and busy time
 * of the chosen one. While [chosenDay] is not in the plan, it is the first.
 */
@Composable
internal fun PlanPage(
    shown: HelperPlanState.Shown,
    now: Now,
    chosenDay: LocalDate?,
    onChooseDay: (LocalDate) -> Unit,
    openTask: OpenTask?,
    onOpenTask: (OpenTask) -> Unit,
) {
    val nickname = shown.connection.nickname.orEmpty()
    val days = remember(shown.plan, now) { HelperPlanView.days(shown.plan, now) }
    val chosen = days.firstOrNull { it.date == chosenDay } ?: days.firstOrNull()
    Column {
        val endsInS = nickname.lastOrNull()?.lowercaseChar()?.let { it in S_SOUNDS } == true
        PageHeading(stringResource(if (endsInS) Res.string.helper_plan_of_s else Res.string.helper_plan_of, nickname))
        Text(
            dateWords(now.date),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (chosen == null) {
        Text(stringResource(Res.string.helper_no_plan_yet), style = MaterialTheme.typography.bodyLarge)
    } else {
        DaysPanel(days, chosen.date, nickname, onChooseDay)
        DayPanel(chosen, openTask, onOpenTask)
    }
}

/** A white box on the page with a heading and a line below it. */
@Composable
internal fun Panel(
    title: String,
    below: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text(
                below,
                Modifier.padding(bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

/** A date as "Torsdag 17/12". */
@Composable
internal fun dateWords(date: LocalDate): String {
    val name = stringResource(date.dayOfWeek.dayName())
    return listOf(name, date.format(dayMonth)).joinToString(" ")
}

@Composable
private fun DayPanel(
    day: HelperPlanDay,
    openTask: OpenTask?,
    onOpenTask: (OpenTask) -> Unit,
) {
    val catalogue = rememberPictograms(wanted = true)
    val title = if (day.isToday) stringResource(Res.string.next_due_today) else dateWords(day.date)
    val load = listOfNotNull(energyWords(day.load), tasksWords(day.load), levelWords(day.load))
    Panel(title, load.joinToString(" · "), Modifier.testTag(HelperTags.DAY)) {
        if (day.tasks.isEmpty()) {
            Text(stringResource(Res.string.helper_day_empty), style = MaterialTheme.typography.bodyLarge)
        }
        BusyAmongRows(day.tasks, { it.time }, day.busy, busyRow = { BusyLine(it) }) { row ->
            val task = OpenTask(row.taskId, row.repeatDate)
            TaskLine(row, catalogue, isOpen = task == openTask) { onOpenTask(task) }
            HorizontalDivider()
        }
    }
}

/** A task of the day; pressing it opens it. The focus comes back here when it is closed (AC-44). */
@Composable
private fun TaskLine(
    row: HelperTaskRow,
    catalogue: PictogramCatalogue?,
    isOpen: Boolean,
    onOpen: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var hasBeenOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isOpen) {
        if (hasBeenOpen && !isOpen) focus.requestFocus()
        hasBeenOpen = isOpen
    }
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(HelperTags.task(row.taskId, row.repeatDate))
            .focusRequester(focus)
            .clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 48.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Picture(row, catalogue)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
                if (row.anchored) AnchorIcon(Modifier.size(18.dp))
                // Decorative: the line below says that it moved.
                if (row.moved) Icon(painterResource(Res.drawable.ic_moved), null, Modifier.size(18.dp))
            }
            StatusText(row.status)
            if (row.moved) QuietText(movedWords(row.lastMove))
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(timeWords(row), style = MaterialTheme.typography.bodyMedium)
            QuietText(stringResource(Res.string.helper_points, row.energy))
        }
    }
}

@Composable
private fun StatusText(status: HelperTaskStatus) {
    val stands = status == HelperTaskStatus.NOT_MARKED
    val colors = MaterialTheme.colorScheme
    Text(
        stringResource(status.words()),
        style = MaterialTheme.typography.bodySmall,
        color = if (stands) colors.error else colors.onSurfaceVariant,
        fontWeight = if (stands) FontWeight.SemiBold else FontWeight.Normal,
    )
}

@Composable
internal fun QuietText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The task's time, or that it can be done at any time of its day. */
@Composable
internal fun timeWords(row: HelperTaskRow): String {
    val time = row.time ?: return stringResource(Res.string.task_form_preferred_any)
    return time.format(hourMinute)
}

/**
 * The task's pictogram, or its type's icon when it has none the set knows. Decorative, as the title is beside it.
 * An empty space while the set loads, so the row does not jump.
 */
@Composable
private fun Picture(
    row: HelperTaskRow,
    catalogue: PictogramCatalogue?,
) {
    val size = Modifier.size(24.dp)
    val pictogram = row.pictogram?.let { catalogue?.byId(it) }
    when {
        pictogram != null -> Image(painterResource(pictogram.drawable), null, size)
        row.pictogram != null && catalogue == null -> Spacer(size)
        else -> Icon(painterResource(row.type.icon()), null, size, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun BusyLine(block: BusyItem) {
    val start = block.start.format(hourMinute)
    val end = block.end.format(hourMinute)
    val words =
        block.title?.let { stringResource(Res.string.helper_busy_titled, it, start, end) }
            ?: stringResource(Res.string.week_busy_range, start, end)
    QuietText(
        words,
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .testTag(HelperTags.BUSY)
            .background(MaterialTheme.colorScheme.background, RoundedCornerShape(10.dp))
            .padding(12.dp),
    )
}
