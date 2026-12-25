package app.stow.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import app.stow.client.net.StowApi
import app.stow.client.store.LocalStore
import app.stow.client.sync.SyncEngine
import app.stow.client.views.DayPlace
import app.stow.client.views.PushFlow
import app.stow.client.views.StoredPushUndo
import app.stow.client.views.SyncPushPort
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import app.stow.ui.next.PostponeActions
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.next.UndoOffer
import app.stow.ui.today.DayActions
import app.stow.ui.today.PushActions
import app.stow.ui.today.PushScreenFlow
import app.stow.ui.today.TodayActions
import app.stow.ui.today.TodayFlow
import app.stow.ui.today.TodayRowActions
import app.stow.ui.today.TodayScreen
import app.stow.ui.week.MoveChoiceActions
import app.stow.ui.week.OpenDayScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** How often Today looks again while it shows: Now follows the time, and the push's Undo goes on a new day. */
private val TODAY_TICK = 1.minutes

/** The phone's local date and time from [clock], in the phone's current time zone (read on every call). */
internal fun phoneNow(clock: Clock): () -> Now =
    {
        val local = clock.now().toLocalDateTime(TimeZone.currentSystemDefault())
        Now(local.date, local.time)
    }

/**
 * The push screen's state holder over the engine and the API (AC-28, AC-29).
 * The main screen keeps it, and the push's Undo is kept in the phone's store, so it lasts the day across view
 * changes and app restarts (T-21b).
 */
@Composable
internal fun rememberPushScreenFlow(engine: SyncEngine): PushScreenFlow {
    val api = koinInject<StowApi>()
    val clock = koinInject<Clock>()
    val store = koinInject<LocalStore>()
    return remember(engine, api, clock, store) {
        val push = PushFlow(SyncPushPort(engine, api), keeper = StoredPushUndo(store))
        PushScreenFlow(push, engine.plan, phoneNow(clock))
    }
}

/**
 * The Today view (AC-25 … AC-29, with AC-24 and AC-39) over the engine's plan and this phone's snoozes.
 * A tapped empty calendar slot goes to [onAddAt] with its day and time (the add sheet, AC-26); a tapped task
 * goes to [onOpenTask] (the task sheet, AC-37).
 * With a [day], that day opened from the Week view shows in the Today layout, with [onBack] to the week (AC-30).
 * Without a [day] it starts on today and the arrows lead to other days (AC-40); a change of [todayAsked] leads back.
 * Today itself has the check-in cards on top (spec 004 AC-17 … AC-19), the other days do not; Make smaller goes to
 * [onSmaller] with the occurrence id.
 */
@Composable
internal fun TodayRoot(
    engine: SyncEngine,
    store: LocalStore,
    push: PushScreenFlow,
    day: LocalDate? = null,
    onBack: () -> Unit = {},
    onAddAt: (LocalDate, LocalTime) -> Unit,
    onOpenTask: (TodayRow) -> Unit,
    onSmaller: (String) -> Unit = {},
    todayAsked: Int = 0,
) {
    val clock = koinInject<Clock>()
    val scope = rememberCoroutineScope()
    val flow =
        remember(engine, store, clock, day) {
            val snoozes = StoredSnoozes(store) { TimeZone.currentSystemDefault() }
            TodayFlow(engine.plan, phoneNow(clock), engine::enqueue, engine::cancel, snoozes, day)
        }
    LaunchedEffect(flow) { engine.plan.collect { flow.refresh() } }
    LaunchedEffect(flow, todayAsked) { if (day == null) flow.showToday() }
    LaunchedEffect(flow, push) {
        while (true) {
            push.refresh()
            delay(TODAY_TICK)
            flow.refresh()
        }
    }
    val state by flow.state.collectAsState()
    val pushState by push.state.collectAsState()
    val addAt by rememberUpdatedState(onAddAt)
    val openTask by rememberUpdatedState(onOpenTask)
    val actions =
        remember(flow, push) {
            TodayActionsOf(flow, push, { day, time -> addAt(day, time) }, { openTask(it) }) { scope.launch { it() } }
        }
    if (day == null) {
        Column(Modifier.fillMaxSize()) {
            val isToday = state.today?.let { it.place == DayPlace.TODAY } ?: true
            if (isToday) CheckInRoot(engine, onSmaller)
            Box(Modifier.weight(1f)) { TodayScreen(state, pushState, actions) }
        }
    } else {
        OpenDayScreen(state, pushState, actions, onBack)
    }
}

/**
 * [TodayActions] onto [flow] and [push], an empty calendar slot to [onAddAt], a tapped task to [onOpenTask];
 * suspending work goes to [launch].
 */
private class TodayActionsOf(
    private val flow: TodayFlow,
    push: PushScreenFlow,
    private val onAddAt: (LocalDate, LocalTime) -> Unit,
    onOpenTask: (TodayRow) -> Unit,
    private val launch: (suspend () -> Unit) -> Unit,
) : TodayActions,
    TodayRowActions by TodayRowActionsOf(flow, onOpenTask, launch),
    PostponeActions by PostponeActionsOf(flow, launch),
    PushActions by PushActionsOf(push, launch),
    MoveChoiceActions by MoveChoiceActionsOf(flow, launch),
    DayActions by DayActionsOf(flow, launch) {
    override fun tickGone(offer: UndoOffer) = launch { flow.tickGone(offer) }

    override fun undo() = launch { flow.undo() }

    override fun undoGone() = flow.undoGone()

    override fun toggleDone() = flow.toggleDone()

    override fun toggleEarlier() = flow.toggleEarlier()

    override fun showCalendar(shown: Boolean) = flow.showCalendar(shown)

    override fun addAt(
        day: LocalDate,
        time: LocalTime,
    ) = onAddAt(day, time)
}

/** The arrows to other days and "I dag" onto [flow] (AC-40). */
private class DayActionsOf(
    private val flow: TodayFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : DayActions {
    override fun dayBefore() = showDay { it.dayBefore }

    override fun dayAfter() = showDay { it.dayAfter }

    override fun backToToday() = launch { flow.showToday() }

    private fun showDay(dayFrom: (Today) -> LocalDate?) =
        launch {
            flow.state.value.today
                ?.let(dayFrom)
                ?.let { flow.showDay(it) }
        }
}

/** What is done on a task's card onto [flow], a tapped task to [onOpenTask]. */
private class TodayRowActionsOf(
    private val flow: TodayFlow,
    private val onOpenTask: (TodayRow) -> Unit,
    private val launch: (suspend () -> Unit) -> Unit,
) : TodayRowActions {
    override fun tick(row: TodayRow) = launch { flow.tick(row) }

    override fun untick(row: TodayRow) = launch { flow.untick(row) }

    override fun openTask(row: TodayRow) = onOpenTask(row)

    override fun skipEarlier(row: TodayRow) = launch { flow.skipEarlier(row) }

    override fun postpone(row: TodayRow) = flow.openPostpone(row)
}

/** Move and its day choice onto [flow]. */
private class MoveChoiceActionsOf(
    private val flow: TodayFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : MoveChoiceActions {
    override fun moveChoice(row: TodayRow) = flow.moveChoice(row)

    override fun chooseDay(date: LocalDate) = launch { flow.chooseDay(date) }

    override fun closeDayChoice() = flow.closeDayChoice()
}

/** The Postpone sheet's choices onto [flow]. */
private class PostponeActionsOf(
    private val flow: TodayFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : PostponeActions {
    override fun closePostpone() = flow.closePostpone()

    override fun later(minutes: Int) = launch { flow.later(minutes) }

    override fun pickTime(time: LocalTime) = launch { flow.pickTime(time) }

    override fun anotherDay() = launch { flow.anotherDay() }

    override fun skip() = launch { flow.skip() }
}

/** The push controls and screen onto [push]. */
private class PushActionsOf(
    private val push: PushScreenFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : PushActions {
    override fun openPush() = launch { push.open() }

    override fun cancelPush() = push.cancel()

    override fun confirmPush() = launch { push.confirm() }

    override fun undoPush() = launch { push.undo() }

    override fun pushMessageShown() = push.messageShown()
}
