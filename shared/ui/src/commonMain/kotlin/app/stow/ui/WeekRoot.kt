package app.stow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import app.stow.client.store.LocalStore
import app.stow.client.sync.SyncEngine
import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.ui.next.UndoOffer
import app.stow.ui.today.PushScreenFlow
import app.stow.ui.week.DayChoiceActions
import app.stow.ui.week.ExpiredActions
import app.stow.ui.week.MarkActions
import app.stow.ui.week.WaitingActions
import app.stow.ui.week.WeekActions
import app.stow.ui.week.WeekFlow
import app.stow.ui.week.WeekScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** How often the Week view looks again while it shows, so a new day moves the rows on. */
private val WEEK_TICK = 1.minutes

/**
 * The Week view (AC-30 to AC-34) over the engine's plan; a tapped day opens in the Today layout
 * ([TodayRoot] with that day) until the user goes back; an empty slot there goes to [onAddAt] (AC-26), and a
 * tapped task, there or in the week, to [onOpenTask] (AC-37).
 */
@Composable
internal fun WeekRoot(
    engine: SyncEngine,
    store: LocalStore,
    push: PushScreenFlow,
    onAddAt: (LocalDate, LocalTime) -> Unit,
    onOpenTask: (TodayRow) -> Unit,
) {
    val clock = koinInject<Clock>()
    val scope = rememberCoroutineScope()
    val flow = remember(engine, clock) { WeekFlow(engine.plan, phoneNow(clock), engine::enqueue, engine::cancel) }
    LaunchedEffect(flow) { engine.plan.collect { flow.refresh() } }
    LaunchedEffect(flow) {
        while (true) {
            delay(WEEK_TICK)
            flow.refresh()
        }
    }
    val state by flow.state.collectAsState()
    val openTask by rememberUpdatedState(onOpenTask)
    val actions = remember(flow) { WeekActionsOf(flow, { openTask(it) }) { scope.launch { it() } } }
    val openDay = state.openDay
    if (openDay == null) {
        WeekScreen(state, actions)
    } else {
        TodayRoot(engine, store, push, openDay, flow::closeDay, onAddAt, onOpenTask)
    }
}

/** [WeekActions] onto [flow], a tapped task to [onOpenTask]; suspending work goes to [launch]. */
private class WeekActionsOf(
    private val flow: WeekFlow,
    private val onOpenTask: (TodayRow) -> Unit,
    private val launch: (suspend () -> Unit) -> Unit,
) : WeekActions,
    DayChoiceActions by DayChoiceActionsOf(flow, launch),
    WaitingActions by WaitingActionsOf(flow, launch),
    ExpiredActions by ExpiredActionsOf(flow, launch),
    MarkActions by MarkActionsOf(flow, launch) {
    override fun openDay(date: LocalDate) = flow.openDay(date)

    override fun openTask(row: TodayRow) = onOpenTask(row)

    override fun done(row: TodayRow) = launch { flow.done(row) }

    override fun untick(row: TodayRow) = launch { flow.untick(row) }

    override fun tickGone(offer: UndoOffer) = launch { flow.tickGone(offer) }

    override fun drag(
        occurrenceId: String,
        toDate: LocalDate,
    ) = launch { flow.drag(occurrenceId, toDate) }
}

/** The day choice and the Anchored ask onto [flow]. */
private class DayChoiceActionsOf(
    private val flow: WeekFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : DayChoiceActions {
    override fun moveChoice(row: TodayRow) = flow.moveChoice(row)

    override fun placeChoice(entry: WaitingEntry) = flow.placeChoice(entry)

    override fun chooseDay(date: LocalDate) = launch { flow.chooseDay(date) }

    override fun closeDayChoice() = flow.closeDayChoice()

    override fun answerUnanchor(yes: Boolean) = launch { flow.answerUnanchor(yes) }
}

/** The waiting list and its Undo bar onto [flow]. */
private class WaitingActionsOf(
    private val flow: WeekFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : WaitingActions {
    override fun openWaiting() = flow.openWaiting()

    override fun closeWaiting() = flow.closeWaiting()

    override fun letGo(entry: WaitingEntry) = launch { flow.letGo(entry) }

    override fun undo() = launch { flow.undo() }

    override fun undoGone() = flow.undoGone()
}

/** The expired list onto [flow]. */
private class ExpiredActionsOf(
    private val flow: WeekFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : ExpiredActions {
    override fun openExpired() = flow.openExpired()

    override fun closeExpired() = flow.closeExpired()

    override fun filterExpired(filter: ExpiredFilter) = launch { flow.filterExpired(filter) }

    override fun replan(entry: ExpiredEntry) = launch { flow.replan(entry) }
}

/** The moved mark onto [flow]. */
private class MarkActionsOf(
    private val flow: WeekFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : MarkActions {
    override fun openMark(occurrenceId: String) = flow.openMark(occurrenceId)

    override fun closeMark() = flow.closeMark()

    override fun undoMove() = launch { flow.undoMove() }
}
