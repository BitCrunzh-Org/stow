package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperTaskFilter
import app.stow.client.helper.HelperTaskList
import app.stow.client.helper.HelperTasksView
import app.stow.domain.Now
import app.stow.domain.helper.HelperAction
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_app_title
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_coming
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

/** What the helper has chosen in the areas that show the plan; it holds nothing of the plan itself. */
@Stable
private class PlanChoices {
    var day by mutableStateOf<LocalDate?>(null)
    var tasks by mutableStateOf(TaskChoices())
    var openTask by mutableStateOf<OpenTask?>(null)
}

/**
 * The helper view (slice 005 AC-21, AC-22): who is signed in, the six areas and the chosen one, or in its place why
 * there is no plan to show. An opened task lies over it all. Holds only the chosen area, the chosen day, the
 * chosen list of tasks with its filter, and which task is open; everything shown of the plan comes from [state], so
 * it is gone when the plan is (AC-5). So is what the helper has typed in a task's form, which is sent with
 * [sendActions]; the actions have no ids yet.
 *
 * [now] is the user's local date and time, and [zone] that of the time older data is from.
 *
 * An [invitationPage] lies in place of the areas. [overlay] lies over it all, as an opened task does, and is told
 * whether the page is wide. [notes] are above whichever area is open, and [connectionArea] is the Connection area
 * with its heading, shown also without a plan (AC-28).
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
    invitationPage: (@Composable () -> Unit)? = null,
    overlay: (@Composable (isWide: Boolean) -> Unit)? = null,
    notes: @Composable () -> Unit = {},
    connectionArea: @Composable () -> Unit,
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
    val changes = rememberTaskChanges(shown, now, sendActions) { choices.openTask = null }
    val form by changes.form.collectAsState()
    // An invitation lies in place of them until it is answered.
    val showsChanges = changes.isOpen(form) && shown != null && invitationPage == null

    BoxWithConstraints(Modifier.fillMaxSize().testTag(HelperTags.PAGE)) {
        val isWide = maxWidth >= WIDE_FROM
        val isCovered = details != null || showsChanges || overlay != null
        // Under an open task the page is not there for screen readers, as it is not for the keyboard.
        Column(if (isCovered) Modifier.clearAndSetSemantics {} else Modifier) {
            Header(helperNickname.takeIf { isWide }, signOutFailed, onSignOut)
            invitationPage?.invoke() ?: AreaLayout(isWide, area, { area = it }, shown?.connection?.nickname) {
                stateWords(state, now, zone)?.let { StateLine(it) }
                notes()
                when {
                    area == HelperArea.CONNECTION -> {
                        connectionArea()
                    }

                    shown != null -> {
                        PlanArea(area, shown, now, isWide, choices) {
                            AddTaskButton(form, changes)
                        }
                    }
                }
            }
        }
        if (showsChanges) {
            TaskChangesView(changes, form, isWide)
        } else {
            DetailsOf(details, shown, isWide, changes) { choices.openTask = null }
        }
        overlay?.invoke(isWide)
    }
}

/** The opened task, if any, with its buttons. */
@Composable
private fun DetailsOf(
    details: HelperOpenedTask?,
    shown: HelperPlanState.Shown?,
    isWide: Boolean,
    changes: HelperTaskChanges,
    onClose: () -> Unit,
) {
    if (details == null || shown == null) return
    TaskDetails(details, shown.connection.nickname.orEmpty(), isWide, onClose) {
        TaskButtons(details, shown.connection, changes)
    }
}

/** What the helper adds, edits and deletes; closed when there is no plan any more (AC-5). */
@Composable
private fun rememberTaskChanges(
    shown: HelperPlanState.Shown?,
    now: Now,
    sendActions: suspend (List<Action>) -> HelperSendResult,
    onDone: () -> Unit,
): HelperTaskChanges {
    val latestShown = rememberUpdatedState(shown)
    val latestNow = rememberUpdatedState(now)
    val latestSend = rememberUpdatedState(sendActions)
    val scope = rememberCoroutineScope()
    val changes =
        remember {
            val page = PageNow({ latestShown.value }, { latestNow.value }, { latestSend.value })
            HelperTaskChanges(page, scope, onDone)
        }
    LaunchedEffect(shown == null) { if (shown == null) changes.close() }
    return changes
}

/** The chosen [area] of those that show the plan. [addButton] adds a task, where the helper may. */
@Composable
private fun PlanArea(
    area: HelperArea,
    shown: HelperPlanState.Shown,
    now: Now,
    isWide: Boolean,
    choices: PlanChoices,
    addButton: @Composable () -> Unit,
) {
    when (area) {
        HelperArea.PLAN -> {
            PlanPage(shown, now, choices.day, { choices.day = it }, choices.openTask) { choices.openTask = it }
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
                addButton = { if (HelperActions.allows(HelperAction.ADD_TASK, shown.connection)) addButton() },
            )
        }

        else -> {
            ComingPage(area)
        }
    }
}

/** The web app's name, who is signed in where there is room for it ([helperNickname]), and Sign out. */
@Composable
private fun Header(
    helperNickname: String?,
    signOutFailed: Boolean,
    onSignOut: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(Res.string.helper_app_title),
                    Modifier.weight(1f).testTag(HelperTags.TITLE),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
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

/** An area that a later task builds. */
@Composable
private fun ComingPage(area: HelperArea) {
    PageHeading(stringResource(area.label()))
    Text(
        stringResource(Res.string.helper_coming),
        Modifier.testTag(HelperTags.COMING),
        style = MaterialTheme.typography.bodyLarge,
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
