// The parts of the phone's Helpers page that tell what the helper does (slice 005 AC-12, AC-40).
@file:Suppress("ktlint:standard:filename")

package app.stow.ui.helpers

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.stow.api.helper.ConnectedHelperDto
import app.stow.ui.helper.dateInSentence
import app.stow.ui.resources.Res
import app.stow.ui.resources.helpers_activity
import app.stow.ui.resources.helpers_last_active_day
import app.stow.ui.resources.helpers_last_active_today
import app.stow.ui.resources.helpers_last_active_yesterday
import app.stow.ui.resources.helpers_not_active_yet
import app.stow.ui.resources.helpers_seen
import app.stow.ui.resources.helpers_sent_alerts
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.stringResource

/** What the user can look at, each on a page of its own: what the helper sees (AC-12), and what they did (AC-40). */
internal enum class HelperList { SEEN, ACTIVITY, SENT_ALERTS }

/** The rows for those in [shown]; [onOpen] opens the page of one. */
internal class HelperListRows(
    val shown: Set<HelperList>,
    val onOpen: (HelperList) -> Unit,
)

/** What the pages of Activity and Alerts sent report. */
internal interface HelperListActions {
    /** Adds the older ones. */
    fun more()

    /** Asks for the list again. */
    fun retry()

    fun back()
}

/** What the page of what the helper sees reports. */
internal interface SeenByHelperActions {
    /** Asks for it again. */
    fun retry()

    fun back()
}

/** Opens what [helperNickname] sees (AC-12), while they are connected. */
@Composable
internal fun SeenRow(
    rows: HelperListRows,
    helperNickname: String,
) {
    if (HelperList.SEEN !in rows.shown) return
    OutlinedButton({ rows.onOpen(HelperList.SEEN) }, Modifier.fillMaxWidth().testTag(HelpersTags.SEEN)) {
        Text(stringResource(Res.string.helpers_seen, helperNickname))
    }
}

@Composable
internal fun ListRows(rows: HelperListRows) {
    if (HelperList.ACTIVITY in rows.shown) {
        OtherButton(Res.string.helpers_activity, HelpersTags.ACTIVITY) { rows.onOpen(HelperList.ACTIVITY) }
    }
    if (HelperList.SENT_ALERTS in rows.shown) {
        OtherButton(Res.string.helpers_sent_alerts, HelpersTags.SENT_ALERTS) { rows.onOpen(HelperList.SENT_ALERTS) }
    }
}

/** The day the connected [helper] was last active, never the time (AC-12). */
@Composable
internal fun LastActive(
    helper: ConnectedHelperDto,
    today: LocalDate,
) {
    val words =
        when (val day = helper.lastActive) {
            null -> stringResource(Res.string.helpers_not_active_yet, helper.nickname)
            today -> stringResource(Res.string.helpers_last_active_today)
            today.minus(1, DateTimeUnit.DAY) -> stringResource(Res.string.helpers_last_active_yesterday)
            else -> stringResource(Res.string.helpers_last_active_day, dateInSentence(day))
        }
    BodyText(words, Modifier.testTag(HelpersTags.LAST_ACTIVE))
}
