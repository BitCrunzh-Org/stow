package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.helper.HandledRequest
import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.client.helper.HelperTaskFilter
import app.stow.client.helper.HelperTaskList
import app.stow.client.helper.HelperTasksView
import app.stow.domain.Now
import app.stow.domain.helper.HelperAction
import app.stow.planner.StatsPeriod
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_app_title
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_sign_out_problem
import app.stow.ui.resources.helper_signed_in_as
import app.stow.ui.resources.helper_state_not_allowed
import app.stow.ui.resources.helper_state_not_connected
import app.stow.ui.resources.helper_state_old
import app.stow.ui.resources.helper_state_old_day
import app.stow.ui.resources.helper_state_paused
import app.stow.ui.resources.helper_state_unreachable
import app.stow.ui.resources.helper_state_waiting
import app.stow.ui.resources.settings_sign_out
import app.stow.ui.text.dayMonth
import app.stow.ui.today.hourMinute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/** Below this width the areas are tabs above the page, else a menu beside it. */
private val WIDE_FROM = 760.dp

/** The task shown over the page, by what names its occurrence; without [repeatDate] the task itself. */
internal data class OpenTask(
    val taskId: String,
    val repeatDate: LocalDate?,
)

/** What the helper has chosen to see in the Tasks area. */
internal data class TaskChoices(
    val list: HelperTaskList = HelperTaskList.ALL,
    val filter: HelperTaskFilter = HelperTaskFilter(),
)

/** What the user's screen is shown as wide as in "Brugerens visning" (AC-25a). */
internal enum class ViewLayout { PHONE, TABLET }

/** What the helper has chosen to see in "Brugerens visning"; without a [view] it is the user's start view. */
internal data class UserViewChoices(
    val view: AppViewDto? = null,
    /** The day opened in Week. */
    val openDay: LocalDate? = null,
    val isCalendar: Boolean = false,
    val isDoneOpen: Boolean = false,
    val isEarlierOpen: Boolean = false,
    val layout: ViewLayout = ViewLayout.PHONE,
)

/** What the helper has chosen in the areas that show the plan; it holds nothing of the plan itself. */
@Stable
private class PlanChoices {
    var day by mutableStateOf<LocalDate?>(null)
    var tasks by mutableStateOf(TaskChoices())
    var openTask by mutableStateOf<OpenTask?>(null)
    var period by mutableStateOf<StatsPeriod>(StatsPeriod.Last7Days)
    var userView by mutableStateOf(UserViewChoices())
}

/**
 * The helper view (slice 005 AC-21, AC-22): who is signed in, the six areas and the chosen one, or in its place why
 * there is no plan to show. An opened task lies over it all. Holds only the chosen area, the chosen day, the chosen
 * list of tasks with its filter, the period of the statistics, what is chosen in the user's view, and which task is
 * open; everything shown of the plan comes from [state], so it is gone when the plan is (AC-5). So is what the helper
 * has typed in a task's form, which is sent with [sendActions]; only a push has an id yet. [loadPushPreview] asks what
 * a push would do. Done and Skip are held a while before they are sent, but not when the page is [hidden]. What is
 * changed in the user's settings, or in the helper's own for alerts, goes to [sendSettings], and what is marked Handled
 * in Attention to [sendHandled].
 *
 * [notifications] are those of this browser, for the alert settings. Each time [opensAttention] says so, as when one of
 * them is pressed, Attention is chosen just as in the menu.
 *
 * [now] is the user's local date and time, and [zone] that of the time older data is from.
 *
 * An [invitationPage] lies in place of the areas. [overlay] lies over it all, as an opened task does, and is told
 * whether the page is wide. [notes] are above whichever area is open, and [connectionArea] is the Connection area
 * with its heading, shown also without a plan (AC-28). It places the alert settings it is given, which show nothing
 * when the helper has none (AC-37).
 *
 * With [LocalReadOnly] it is what the user sees of it on their phone (AC-12): always narrow, and without the header.
 */
@Composable
fun HelperFrame(
    state: HelperPlanState,
    now: Now,
    zone: TimeZone,
    helperNickname: String,
    signOutFailed: Boolean,
    onSignOut: () -> Unit,
    sendActions: suspend (List<Action>) -> HelperSendResult,
    loadPushPreview: suspend () -> HelperPreviewResult,
    sendSettings: suspend (HelperSettingsChange) -> HelperSendResult,
    sendHandled: suspend (HandledRequest) -> HelperSendResult,
    notifications: BrowserNotifications,
    hidden: Flow<Unit> = emptyFlow(),
    opensAttention: Flow<Unit> = emptyFlow(),
    invitationPage: (@Composable () -> Unit)? = null,
    overlay: (@Composable (isWide: Boolean) -> Unit)? = null,
    notes: @Composable () -> Unit = {},
    connectionArea: @Composable (alertSettings: @Composable () -> Unit) -> Unit,
) {
    var area by remember { mutableStateOf(HelperArea.START) }
    val choices = remember { PlanChoices() }
    val shown = state as? HelperPlanState.Shown
    val details =
        choices.openTask
            ?.takeIf { invitationPage == null }
            ?.let { open -> shown?.let { HelperTasksView.opened(it.plan, open.taskId, open.repeatDate, now) } }
    // Forgotten when it leaves the plan, so it does not open by itself if it comes back.
    LaunchedEffect(choices.openTask, details == null) { if (details == null) choices.openTask = null }
    val doing =
        rememberDoing(shown, now, sendActions, loadPushPreview, sendSettings, sendHandled, hidden) {
            choices.openTask = null
        }
    val onArea = { chosen: HelperArea ->
        area = chosen
        doing.marks.sendNow()
    }
    LaunchedEffect(opensAttention) { opensAttention.collect { onArea(HelperArea.ATTENTION) } }
    LaunchedEffect(choices.openTask) { doing.leaveTask() }
    // An invitation lies in place of them until it is answered.
    val sheet = openSheet(doing, details).takeIf { shown != null && invitationPage == null }

    Column(Modifier.fillMaxSize().testTag(HelperTags.PAGE)) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val isWide = isWide(maxWidth)
            val isCovered = sheet != null || overlay != null
            // Under an open task the page is not there for screen readers, as it is not for the keyboard.
            Column(if (isCovered) Modifier.clearAndSetSemantics {} else Modifier) {
                Header(helperNickname.takeIf { isWide }, signOutFailed) { doing.beforeSignOut(onSignOut) }
                val settingsBar: @Composable () -> Unit = {
                    SettingsBar(doing.settings, shown.takeIf { area == HelperArea.PLAN }, isWide)
                    if (area == HelperArea.CONNECTION) SavedBar(doing.alerts.changes, isWide)
                }
                val nickname = shown?.connection?.nickname
                // A day opened far down in the user's Week starts at its top.
                val pageKey = doing.settings.pageKey to choices.userView.openDay
                invitationPage?.invoke() ?: AreaLayout(isWide, area, onArea, nickname, pageKey, settingsBar) {
                    stateWords(state, now, zone)?.let { StateLine(it) }
                    notes()
                    when {
                        area == HelperArea.CONNECTION -> {
                            connectionArea { AlertSettingsPanel(doing.alerts, notifications, shown) }
                        }

                        shown != null -> {
                            PlanArea(area, shown, now, zone, isWide, choices, doing)
                        }
                    }
                }
            }
            if (shown != null) OpenSheet(sheet, doing, shown, now, isWide) { choices.openTask = null }
            overlay?.invoke(isWide)
        }
        if (shown != null) PageNotes(doing, shown.connection.nickname.orEmpty())
    }
}

@Composable
private fun isWide(width: Dp): Boolean = width >= WIDE_FROM && !LocalReadOnly.current

/** The chosen [area] of those that show the plan, with the buttons for what the helper may do there. */
@Composable
private fun PlanArea(
    area: HelperArea,
    shown: HelperPlanState.Shown,
    now: Now,
    zone: TimeZone,
    isWide: Boolean,
    choices: PlanChoices,
    doing: HelperDoing,
) {
    val may = { action: HelperAction -> HelperActions.allows(action, shown.connection) }
    when (area) {
        HelperArea.ATTENTION -> {
            AttentionPage(
                plan = shown.plan,
                now = now,
                zone = zone,
                isWide = isWide,
                handling = doing.handling,
                openTask = choices.openTask,
                onOpenTask = { choices.openTask = it },
            )
        }

        HelperArea.PLAN -> {
            if (doing.settings.isOpen) {
                SettingsOfUser(doing.settings, shown)
            } else {
                PlanPage(
                    shown = shown,
                    now = now,
                    isWide = isWide,
                    doing = doing,
                    chosenDay = choices.day,
                    onChooseDay = { choices.day = it },
                    openTask = choices.openTask,
                    onOpenTask = { choices.openTask = it },
                    besideHeading = { if (shown.settingsPages().isNotEmpty()) SettingsButton(doing.settings) },
                    belowToday = { if (may(HelperAction.PUSH_REST_OF_TODAY)) PushControls(doing.pushing, now.date) },
                )
            }
        }

        HelperArea.TASKS -> {
            TasksPage(
                plan = shown.plan,
                now = now,
                isWide = isWide,
                choices = choices.tasks,
                onChoose = { choices.tasks = it },
                openTask = choices.openTask,
                onOpenTask = { choices.openTask = it },
                addButton = { if (may(HelperAction.ADD_TASK)) AddTaskButton(doing.changes) },
            )
        }

        HelperArea.STATISTICS -> {
            StatisticsPage(shown.plan, now, choices.period) { choices.period = it }
        }

        HelperArea.USER_VIEW -> {
            UserViewPage(shown.plan, now, choices.userView) { choices.userView = it }
        }

        // Shown also without a plan, so not here.
        HelperArea.CONNECTION -> {}
    }
}

/**
 * The web app's name, who is signed in where there is room for it ([helperNickname]), and Sign out; nothing with
 * [LocalReadOnly].
 */
@Composable
private fun Header(
    helperNickname: String?,
    signOutFailed: Boolean,
    onSignOut: () -> Unit,
) {
    if (LocalReadOnly.current) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            BesideOrBelow(
                end = { SignedIn(helperNickname, onSignOut) },
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                gap = 16.dp,
            ) {
                Text(
                    stringResource(Res.string.helper_app_title),
                    Modifier.testTag(HelperTags.TITLE),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (signOutFailed) {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                    Problem(Res.string.helper_sign_out_problem)
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun SignedIn(
    helperNickname: String?,
    onSignOut: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        helperNickname?.let {
            Text(
                stringResource(Res.string.helper_signed_in_as, it),
                Modifier.testTag(HelperTags.NICKNAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = onSignOut, modifier = Modifier.testTag(HelperTags.SIGN_OUT)) {
            Text(stringResource(Res.string.settings_sign_out))
        }
    }
}

@Composable
internal fun PageHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.testTag(HelperTags.HEADING).semantics { heading() },
        style = MaterialTheme.typography.headlineMedium,
    )
}

/** Why there is no plan, or how old it is; read out by screen readers when it appears. */
@Composable
internal fun StateLine(words: String) {
    Text(
        words,
        Modifier.testTag(HelperTags.STATE).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** What is to say about [state]; null while the plan is up to date. */
@Composable
private fun stateWords(
    state: HelperPlanState,
    now: Now,
    zone: TimeZone,
): String? =
    when (state) {
        HelperPlanState.Loading -> {
            stringResource(Res.string.helper_checking)
        }

        HelperPlanState.Unreachable -> {
            stringResource(Res.string.helper_state_unreachable)
        }

        HelperPlanState.NotAllowed -> {
            stringResource(Res.string.helper_state_not_allowed)
        }

        is HelperPlanState.NotConnected -> {
            val waiting = state.waiting
            stringResource(if (waiting) Res.string.helper_state_waiting else Res.string.helper_state_not_connected)
        }

        is HelperPlanState.Paused -> {
            stringResource(Res.string.helper_state_paused, state.until.format(dayMonth))
        }

        is HelperPlanState.Shown -> {
            if (state.unreachable) oldDataWords(state, now, zone) else null
        }
    }

/** When the plan shown is from: the time, and the day too when that is not today. */
@Composable
private fun oldDataWords(
    state: HelperPlanState.Shown,
    now: Now,
    zone: TimeZone,
): String {
    val fetched = state.fetchedAt.toLocalDateTime(zone)
    val time = fetched.time.format(hourMinute)
    return if (fetched.date == now.date) {
        stringResource(Res.string.helper_state_old, time)
    } else {
        stringResource(Res.string.helper_state_old_day, fetched.date.format(dayMonth), time)
    }
}
