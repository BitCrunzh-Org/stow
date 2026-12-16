package app.stow.ui.nav

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.stow.client.sync.SyncStatus
import app.stow.ui.resources.Res
import app.stow.ui.resources.sync_never
import app.stow.ui.resources.sync_never_waiting
import app.stow.ui.resources.sync_since
import app.stow.ui.resources.sync_since_waiting
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val hourMinute =
    LocalTime.Format {
        hour()
        char(':')
        minute()
    }

/**
 * The quiet sync line (AC-17): "Ikke synkroniseret siden 14:05 · 3 ændringer
 * venter", with the last pull's time in the plan [zone] (AC-19). Shows
 * nothing while sync is quiet; without a pull yet it leaves the time out,
 * and with nothing waiting it leaves the count out.
 */
@Composable
fun SyncLine(
    status: SyncStatus,
    zone: TimeZone,
    modifier: Modifier = Modifier,
) {
    if (status !is SyncStatus.Behind) return
    val time = status.lastPullAt?.let { it.toLocalDateTime(zone).time.format(hourMinute) }
    val waiting = status.waitingChanges
    val words =
        when {
            time != null && waiting > 0 -> pluralStringResource(Res.plurals.sync_since_waiting, waiting, time, waiting)
            time != null -> stringResource(Res.string.sync_since, time)
            waiting > 0 -> pluralStringResource(Res.plurals.sync_never_waiting, waiting, waiting)
            else -> stringResource(Res.string.sync_never)
        }
    Text(
        words,
        modifier.testTag(ShellTags.SYNC_LINE),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
