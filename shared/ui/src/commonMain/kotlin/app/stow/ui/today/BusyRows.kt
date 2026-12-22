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
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_busy
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/**
 * The rows of "Med tidspunkt" (AC-25) with the day's [busy] blocks among them in time order (AC-35 "Busy
 * time"): a busy block goes above the first task that starts after it. [taskRow] draws a task's row.
 */
@Composable
internal fun SetTimeRows(
    rows: List<TodayRow>,
    busy: List<BusyItem>,
    look: RowLook,
    taskRow: @Composable (TodayRow) -> Unit,
) {
    var nextBusy = 0
    rows.forEach { row ->
        val time = row.time
        while (nextBusy < busy.size && (time == null || busy[nextBusy].start <= time)) {
            BusyRow(busy[nextBusy], look)
            nextBusy++
        }
        taskRow(row)
    }
    busy.drop(nextBusy).forEach { BusyRow(it, look) }
}

/**
 * A busy block as a row (AC-35): its title, or "Optaget" without one, and its start time while Time is on.
 * Shown only: it cannot be ticked or opened.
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
            .padding(start = 56.dp)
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
