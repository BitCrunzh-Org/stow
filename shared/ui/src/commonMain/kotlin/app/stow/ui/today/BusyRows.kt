package app.stow.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.BusyItem
import app.stow.client.views.TodayRow
import app.stow.ui.LocalShownToHelper
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_busy
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/**
 * The rows of "Nu og senere" (AC-25) with the day's [busy] blocks among them in time order (AC-35 "Busy
 * time"): a busy block goes above the first task that starts after it. [taskRow] draws a task's row.
 */
@Composable
internal fun SetTimeRows(
    rows: List<TodayRow>,
    busy: List<BusyItem>,
    look: RowLook,
    taskRow: @Composable (TodayRow) -> Unit,
) {
    BusyAmongRows(rows, { it.time }, busy, busyRow = { BusyRow(it, look) }, taskRow)
}

/** [rows] in their order, each busy block above the first of them that starts after it or has no time. */
@Composable
internal fun <T> BusyAmongRows(
    rows: List<T>,
    timeOf: (T) -> LocalTime?,
    busy: List<BusyItem>,
    busyRow: @Composable (BusyItem) -> Unit,
    taskRow: @Composable (T) -> Unit,
) {
    var nextBusy = 0
    rows.forEach { row ->
        val time = timeOf(row)
        while (nextBusy < busy.size && (time == null || busy[nextBusy].start <= time)) {
            busyRow(busy[nextBusy])
            nextBusy++
        }
        taskRow(row)
    }
    busy.drop(nextBusy).forEach { busyRow(it) }
}

/**
 * A busy block as a row (AC-35): its title, or "Optaget" without one, and its start time while Time is on.
 * Shown only: it cannot be ticked or opened, so it is on no card; its text is in line with that of the cards.
 */
@Composable
private fun BusyRow(
    block: BusyItem,
    look: RowLook,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = if (LocalShownToHelper.current) 16.dp else 60.dp)
            .testTag(TodayTags.BUSY_ROW)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column {
            Text(block.title ?: stringResource(Res.string.today_busy), style = MaterialTheme.typography.bodyLarge)
            if (look.details.time) {
                Text(block.start.format(hourMinute), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
