package app.stow.ui.helper

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.HelperNews
import app.stow.client.helper.HelperPlanHolder
import app.stow.client.helper.HelperSession
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alert_notification
import app.stow.ui.resources.helper_alert_notification_s
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

/** The nickname's place in the words, which are read before it is known. */
private const val NICKNAME = "%1\$s"

/**
 * Shows a browser notification each time there are new alerts, which says only whose plan it is about (slice 005
 * AC-38). The answer tells of each press on one.
 *
 * A browser does not draw a hidden page, so nothing here waits for the page to be drawn again. That is why the words
 * are read beforehand. `getString` would do too, but reads with Compose's own reader, which leaves the file in the
 * browser's storage (AC-5).
 */
@Composable
internal fun tellNews(
    session: HelperSession,
    plan: HelperPlanHolder,
    notifications: BrowserNotifications,
): Flow<Unit> {
    val words by rememberUpdatedState(stringResource(Res.string.helper_alert_notification))
    val wordsAfterS by rememberUpdatedState(stringResource(Res.string.helper_alert_notification_s))
    // A press while nobody is signed in opens nothing later.
    val presses = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
    LaunchedEffect(session, plan, notifications) {
        HelperNews(session, plan).follow { nickname ->
            // Empty only until the page's texts have come.
            val title = snapshotFlow { if (nickname.endsInS()) wordsAfterS else words }.first { it.isNotEmpty() }
            notifications.show(title.replace(NICKNAME, nickname)) { presses.tryEmit(Unit) }
        }
    }
    return presses
}
