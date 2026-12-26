package app.stow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.stow.api.AppViewDto
import app.stow.api.BusyBlockDto
import app.stow.client.auth.SessionManager
import app.stow.client.reminders.ExactAlarms
import app.stow.client.sync.SyncEngine
import app.stow.domain.FollowUpLevel
import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import app.stow.domain.ReminderSound
import app.stow.ui.helpers.HelpersRoot
import app.stow.ui.settings.AccountActions
import app.stow.ui.settings.AccountFlow
import app.stow.ui.settings.BusyTimeActions
import app.stow.ui.settings.PlanSettingsActions
import app.stow.ui.settings.PlanSettingsFlow
import app.stow.ui.settings.PlannerSettingsActions
import app.stow.ui.settings.ReminderSettingsActions
import app.stow.ui.settings.ReminderSettingsFlow
import app.stow.ui.settings.SettingsScreen
import app.stow.ui.settings.ViewDetail
import app.stow.ui.settings.ViewSettingsActions
import app.stow.ui.settings.ViewSettingsFlow
import app.stow.ui.settings.setMissedTasks
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import org.koin.compose.getKoin
import org.koin.compose.koinInject

/**
 * The settings over the main screen (AC-21, AC-35, AC-41, AC-49): the view, plan and reminder settings (spec 004
 * AC-3) change through the engine's queue, so the views and the bottom bar show each change at once; the account
 * and Sign out go through the session (AC-9, AC-10); the Helpers page has its own [HelpersRoot] (slice 005
 * AC-6); [onClose] closes them.
 */
@Composable
internal fun SettingsRoot(
    engine: SyncEngine,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val flow = remember(engine) { ViewSettingsFlow(engine.plan, engine::enqueue) }
    LaunchedEffect(flow) { engine.plan.collect { flow.refresh() } }
    val state by flow.state.collectAsState()
    val actions = remember(flow) { ViewSettingsActionsOf(flow) { scope.launch { it() } } }
    val planFlow = remember(engine) { PlanSettingsFlow(engine.plan, engine::enqueue) }
    LaunchedEffect(planFlow) { engine.plan.collect { planFlow.refresh() } }
    val planState by planFlow.state.collectAsState()
    val planActions = remember(planFlow) { PlanSettingsActionsOf(planFlow) { scope.launch { it() } } }
    // Android provides the exact-alarm answer (spec 004 AC-10); elsewhere exact alarms count as allowed.
    val koin = getKoin()
    val exactAlarms = remember(koin) { koin.getOrNull<ExactAlarms>() ?: ExactAlarms { true } }
    val reminderFlow = remember(engine) { ReminderSettingsFlow(engine.plan, engine::enqueue, exactAlarms::allowed) }
    LaunchedEffect(reminderFlow) { engine.plan.collect { reminderFlow.refresh() } }
    val reminders by reminderFlow.state.collectAsState()
    val reminderActions = remember(reminderFlow) { ReminderSettingsActionsOf(reminderFlow) { scope.launch { it() } } }
    val session = koinInject<SessionManager>()
    val accountFlow = remember(session) { AccountFlow(session::account, session::changeNickname, session::signOut) }
    LaunchedEffect(accountFlow) { accountFlow.load() }
    val account by accountFlow.state.collectAsState()
    val accountActions = remember(accountFlow) { AccountActionsOf(accountFlow) { scope.launch { it() } } }
    SettingsScreen(
        state,
        actions,
        planState,
        planActions,
        onClose,
        account,
        accountActions,
        reminders,
        reminderActions,
        helpers = { HelpersRoot(engine, accountFlow) },
    )
}

/** [ReminderSettingsActions] onto [flow]; suspending work goes to [launch]. */
private class ReminderSettingsActionsOf(
    private val flow: ReminderSettingsFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : ReminderSettingsActions {
    override fun bundleTime(time: LocalTime) = launch { flow.setBundleTime(time) }

    override fun gentleRepeats(repeats: Int) = launch { flow.setGentleRepeats(repeats) }

    override fun showTitles(on: Boolean) = launch { flow.setShowTitles(on) }

    override fun sound(sound: ReminderSound) = launch { flow.setSound(sound) }

    override fun anchoredThroughFocus(on: Boolean) = launch { flow.setAnchoredThroughFocus(on) }

    override fun openTaskReminders(on: Boolean) = launch { flow.setOpenTaskReminders(on) }

    override fun followUp(level: FollowUpLevel) = launch { flow.setFollowUp(level) }
}

/** [AccountActions] onto [flow]; suspending work goes to [launch]. */
private class AccountActionsOf(
    private val flow: AccountFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : AccountActions {
    override fun changeNickname(nickname: String) = launch { flow.changeNickname(nickname) }

    // The settings close as soon as the session ends; the wipe after that must still finish (AC-9).
    override fun signOut() = launch { withContext(NonCancellable) { flow.signOut() } }
}

/** [PlanSettingsActions] onto [flow]; suspending work goes to [launch]. */
private class PlanSettingsActionsOf(
    flow: PlanSettingsFlow,
    launch: (suspend () -> Unit) -> Unit,
) : PlanSettingsActions,
    PlannerSettingsActions by PlannerActionsOf(flow, launch),
    BusyTimeActions by BusyActionsOf(flow, launch)

/** [PlannerSettingsActions] onto [flow]; suspending work goes to [launch]. */
private class PlannerActionsOf(
    private val flow: PlanSettingsFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : PlannerSettingsActions {
    override fun dayLimit(
        day: DayOfWeek,
        energy: Int,
        tasks: Int,
    ) = launch { flow.setDayLimit(day, energy, tasks) }

    override fun wakingHours(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ) = launch { flow.setWakingHours(day, start, end) }

    override fun missedTasks(choice: MissedTasks) = launch { flow.setMissedTasks(choice) }

    override fun gracePeriod(minutes: Int) = launch { flow.setGracePeriod(minutes) }

    override fun lookAheadDays(days: Int) = launch { flow.setLookAheadDays(days) }

    override fun autoMove(on: Boolean) = launch { flow.setAutoMove(on) }

    override fun cancelNearNextRepeat(days: Int?) = launch { flow.setCancelNearNextRepeat(days) }

    override fun askAfterMoves(moves: Int) = launch { flow.setAskAfterMoves(moves) }

    override fun lateMarkingDays(days: Int) = launch { flow.setLateMarkingDays(days) }

    override fun timeOfDay(
        part: PreferredTime,
        start: LocalTime,
        end: LocalTime,
    ) = launch { flow.setTimeOfDay(part, start, end) }
}

/** [BusyTimeActions] onto [flow]; suspending work goes to [launch]. */
private class BusyActionsOf(
    private val flow: PlanSettingsFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : BusyTimeActions {
    override fun addBusy() = flow.addBusy()

    override fun editBusy(index: Int) = flow.editBusy(index)

    override fun draft(block: BusyBlockDto) = flow.changeDraft(block)

    override fun saveBusy() = launch { flow.saveBusy() }

    override fun cancelBusy() = flow.cancelBusy()

    override fun removeBusy(index: Int) = launch { flow.removeBusy(index) }
}

/** [ViewSettingsActions] onto [flow]; suspending work goes to [launch]. */
private class ViewSettingsActionsOf(
    private val flow: ViewSettingsFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : ViewSettingsActions {
    override fun startView(view: AppViewDto) = launch { flow.setStartView(view) }

    override fun shown(
        view: AppViewDto,
        shown: Boolean,
    ) = launch { flow.setShown(view, shown) }

    override fun calendar(on: Boolean) = launch { flow.setCalendarOn(on) }

    override fun subtaskProgress(on: Boolean) = launch { flow.setSubtaskProgress(on) }

    override fun detailsOf(view: AppViewDto) = flow.showDetailsOf(view)

    override fun detail(
        view: AppViewDto,
        detail: ViewDetail,
        on: Boolean,
    ) = launch { flow.setDetail(view, detail, on) }
}
