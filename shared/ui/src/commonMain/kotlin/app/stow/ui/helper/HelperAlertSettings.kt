package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.helper.AlertSettingsDto
import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSettingsChange
import app.stow.client.helper.NotificationPermission
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alerts_at_once
import app.stow.ui.resources.helper_alerts_browser
import app.stow.ui.resources.helper_alerts_browser_about
import app.stow.ui.resources.helper_alerts_browser_allow
import app.stow.ui.resources.helper_alerts_browser_blocked
import app.stow.ui.resources.helper_alerts_browser_unsupported
import app.stow.ui.resources.helper_alerts_daily
import app.stow.ui.resources.helper_alerts_email
import app.stow.ui.resources.helper_alerts_quiet
import app.stow.ui.resources.helper_alerts_quiet_end
import app.stow.ui.resources.helper_alerts_quiet_none
import app.stow.ui.resources.helper_alerts_quiet_start
import app.stow.ui.resources.helper_alerts_title
import app.stow.ui.resources.helper_alerts_user_clock
import app.stow.ui.settings.ChoiceRow
import app.stow.ui.settings.RangeLook
import app.stow.ui.settings.RangeSteppers
import app.stow.ui.settings.SwitchRow
import app.stow.ui.settings.shiftedOverMidnight
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

private val QUIET_HOURS =
    RangeLook(
        Res.string.helper_alerts_quiet_start,
        Res.string.helper_alerts_quiet_end,
        HelperTags.ALERT_QUIET_START,
        HelperTags.ALERT_QUIET_END,
    )

/** How the helper gets their own alerts (slice 005 AC-37), saved at each tap. */
@Stable
internal class HelperAlertSettings(
    page: PageNow,
    scope: CoroutineScope,
    problems: PageProblems,
) {
    val changes =
        SavedAtOnce(
            page,
            scope,
            onLate = { problems.add(PageProblem(title = null, it, about = Res.string.helper_alerts_title)) },
            settingsIn = { it.plan.alertSettings },
        ) { opened: AlertSettingsDto, chosen ->
            HelperSettingsChange.Alerts(opened, chosen).let { SettingsTap(it, it::onto) }
        }

    fun email(on: Boolean) = changes.change { it.copy(email = on) }

    fun browser(on: Boolean) = changes.change { it.copy(browser = on) }

    fun daily(on: Boolean) = changes.change { it.copy(daily = on) }

    fun quietHours(
        start: LocalTime,
        end: LocalTime,
    ) = changes.change { it.copy(quietStart = start, quietEnd = end) }
}

/**
 * The helper's own alert settings (slice 005 AC-28, AC-37); nothing when there are none in the plan [shown], as
 * without Get alerts. A change that fails after the helper has gone from here is told on the page they are on.
 */
@Composable
internal fun AlertSettingsPanel(
    alerts: HelperAlertSettings,
    notifications: BrowserNotifications,
    shown: HelperPlanState.Shown?,
) {
    val stored = shown?.plan?.alertSettings ?: return
    val settings = alerts.changes.onto(stored, shown)
    DisposableEffect(alerts) { onDispose { alerts.changes.leave() } }
    Panel(
        stringResource(Res.string.helper_alerts_title),
        stringResource(Res.string.helper_alerts_user_clock, shown.connection.nickname.orEmpty()),
        Modifier.testTag(HelperTags.ALERT_SETTINGS),
    ) {
        Column(Modifier.widthIn(max = PAGE_WIDTH), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val email = stringResource(Res.string.helper_alerts_email)
            SwitchRow(email, HelperTags.ALERT_EMAIL, settings.email) { alerts.email(it) }
            BrowserSwitch(settings.browser, notifications, alerts::browser)
            Column(Modifier.selectableGroup()) {
                val atOnce = stringResource(Res.string.helper_alerts_at_once)
                ChoiceRow(atOnce, HelperTags.ALERT_AT_ONCE, !settings.daily, true) { alerts.daily(false) }
                val daily = stringResource(Res.string.helper_alerts_daily)
                ChoiceRow(daily, HelperTags.ALERT_DAILY, settings.daily, true) { alerts.daily(true) }
            }
            RangeSteppers(
                settings.quietStart,
                settings.quietEnd,
                stringResource(Res.string.helper_alerts_quiet),
                QUIET_HOURS,
                LocalTime::shiftedOverMidnight,
                alerts::quietHours,
            )
            if (settings.quietStart == settings.quietEnd) QuietText(stringResource(Res.string.helper_alerts_quiet_none))
        }
    }
}

/**
 * Whether the helper wants browser notifications, and while they do, what is in the way in this browser. The setting
 * is the helper's in every browser, so what this one allows never changes it.
 */
@Composable
private fun BrowserSwitch(
    on: Boolean,
    notifications: BrowserNotifications,
    onChange: (Boolean) -> Unit,
) {
    val permission by notifications.permission.collectAsState()
    val switch = remember { FocusRequester() }
    var isButtonFocused by remember { mutableStateOf(false) }
    val hasButton = on && permission == NotificationPermission.NOT_ASKED
    // Found while the button is still there, as its focus goes with it.
    val movesOn = remember(hasButton) { !hasButton && isButtonFocused }
    LaunchedEffect(hasButton) { if (movesOn) switch.requestFocus() }

    val words = stringResource(Res.string.helper_alerts_browser)
    SwitchRow(words, HelperTags.ALERT_BROWSER, on, modifier = Modifier.focusRequester(switch)) { turnedOn ->
        // First, as the browser may refuse to ask after the press.
        if (turnedOn && permission == NotificationPermission.NOT_ASKED) notifications.ask()
        onChange(turnedOn)
    }
    QuietText(stringResource(Res.string.helper_alerts_browser_about))
    if (hasButton) {
        OutlinedButton(
            onClick = notifications::ask,
            modifier = Modifier.testTag(HelperTags.ALERT_ALLOW).onFocusChanged { isButtonFocused = it.isFocused },
        ) { Text(stringResource(Res.string.helper_alerts_browser_allow)) }
    }
    val inTheWay =
        when (permission) {
            NotificationPermission.BLOCKED -> Res.string.helper_alerts_browser_blocked
            NotificationPermission.UNSUPPORTED -> Res.string.helper_alerts_browser_unsupported
            NotificationPermission.NOT_ASKED, NotificationPermission.ALLOWED -> null
        }
    if (on && inTheWay != null) Text(stringResource(inTheWay), Modifier.isReadOut())
}
