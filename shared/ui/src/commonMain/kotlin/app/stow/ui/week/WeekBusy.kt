package app.stow.ui.week

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.stow.client.views.BusyItem
import app.stow.ui.resources.Res
import app.stow.ui.resources.week_busy_range
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import org.jetbrains.compose.resources.stringResource

/** A time on the hour as the hour alone, without a leading zero: "8", "14". */
private val hourOnly = LocalTime.Format { hour(Padding.NONE) }

/** A time off the hour as hour and minutes, without a leading zero: "16:30". */
private val hourAndMinute =
    LocalTime.Format {
        hour(Padding.NONE)
        char(':')
        minute()
    }

/** [time] as the Week's busy ranges show it. */
internal fun shortTime(time: LocalTime): String {
    val format = if (time.minute == 0) hourOnly else hourAndMinute
    return time.format(format)
}

/**
 * A day's busy blocks as time ranges, one text each ("Optaget 8–14"), without titles (AC-35 "Busy time").
 * [show] is the Week's Busy time switch, so busy blocks draw nothing while it is off.
 */
@Composable
internal fun BusyRanges(
    busy: List<BusyItem>,
    show: Boolean,
) {
    if (!show) return
    busy.forEach { block ->
        Text(
            stringResource(Res.string.week_busy_range, shortTime(block.start), shortTime(block.end)),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
