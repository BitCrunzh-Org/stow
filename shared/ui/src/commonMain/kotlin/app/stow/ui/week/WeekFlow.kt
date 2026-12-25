package app.stow.ui.week

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.HandMove
import app.stow.client.views.Lists
import app.stow.client.views.MovedMark
import app.stow.client.views.Moves
import app.stow.client.views.SubtaskProgress
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.client.views.Week
import app.stow.client.views.WeekModel
import app.stow.client.views.beforeTicks
import app.stow.domain.Now
import app.stow.ui.next.UndoOffer
import app.stow.ui.task.SubtaskTicking
import app.stow.ui.task.without
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/**
 * What the Week view shows (AC-30, AC-31, AC-32): [week] is null until the
 * plan is loaded; [openDay] is the tapped day shown in the Today layout;
 * [ask] the question before an Anchored task moves; [dayChoice] the open
 * "Flyt til …" or "Sæt på en dag" choice; [waiting] the waiting list,
 * longest waiting first, shown while [waitingOpen]; [undo] the Undo bar after
 * a tick or letting a task go. [expired] is the expired list through [expiredFilter],
 * shown while [expiredOpen] (AC-33); [marks] the moved marks by occurrence id
 * while Week's Moved mark detail is on, and [openMark] the tapped one (AC-34);
 * [progress] the subtask progress by occurrence id, empty while "Vis
 * fremskridt for delopgaver" is off (spec 006 AC-12); [ticked] the tasks just
 * ticked on their cards, by occurrence id, each with the mark that waits: they
 * stay in their place until their time is over (AC-39a).
 */
data class WeekState(
    val week: Week? = null,
    val openDay: LocalDate? = null,
    val ask: HandMove.AskUnanchor? = null,
    val dayChoice: DayChoice? = null,
    val waitingOpen: Boolean = false,
    val waiting: List<WaitingEntry> = emptyList(),
    val undo: UndoOffer? = null,
    val expiredOpen: Boolean = false,
    val expired: List<ExpiredEntry> = emptyList(),
    val expiredFilter: ExpiredFilter = ExpiredFilter(),
    val marks: Map<String, MovedMark> = emptyMap(),
    val openMark: MovedMark? = null,
    val progress: Map<String, SubtaskProgress> = emptyMap(),
    val ticked: Map<String, UndoOffer> = emptyMap(),
)

/** A choice of day: where to move a task to, or where to place a waiting one. */
sealed interface DayChoice {
    val days: List<LocalDate>

    /** Move [row] by hand (the accessible way to drag, AC-31): the week's days but its own. */
    data class Move(
        val row: TodayRow,
        override val days: List<LocalDate>,
    ) : DayChoice

    /** Place the waiting [entry] (AC-32): the week's seven days. */
    data class Place(
        val entry: WaitingEntry,
        override val days: List<LocalDate>,
    ) : DayChoice
}

/** The shown state, its lock and how it is worked out, shared by the parts of [WeekFlow]. */
internal class WeekCore(
    val plan: StateFlow<ShownPlan?>,
    val now: () -> Now,
    val enqueue: suspend (Action) -> Action,
    val cancel: suspend (String) -> Boolean,
) {
    val shown = MutableStateFlow(WeekState())
    val lock = Mutex()

    /**
     * Makes [change] and works out the week, shown at once so that no task is gone in between. While a day is open the
     * week is not on the screen, so no tick keeps its task in place there (AC-39a).
     */
    fun recompute(change: (WeekState) -> WeekState = { it }) {
        val current = plan.value
        val at = now()
        val waiting = current?.let { Lists.waiting(it) }.orEmpty()
        val progress = SubtaskTicking.progressOf(current)
        shown.update { old ->
            val changed = change(old)
            val state = if (changed.openDay == null) changed else changed.copy(ticked = emptyMap())
            val ticked = state.ticked.keys
            state.copy(
                week = current?.let { WeekModel.of(it, at, ticked) },
                waiting = waiting,
                expired = current?.let { Lists.expired(it, at, state.expiredFilter) }.orEmpty(),
                marks = current?.let { Moves.marks(it.beforeTicks(ticked), AppViewDto.WEEK) }.orEmpty(),
                progress = progress,
            )
        }
    }

    /** Works out the week again after a waiting task left the list; an emptied list does not stay open. */
    fun recomputeAfterWaitingLeft() {
        recompute()
        shown.update { if (it.waiting.isEmpty()) it.copy(waitingOpen = false) else it }
    }
}

/** The waiting list's controls (AC-32), and the Undo bar's, also after a tick (AC-29a). */
interface WaitingControls {
    fun openWaiting()

    fun closeWaiting()

    /** Lets [entry] go by skipping it, with the Undo bar (AC-39). */
    suspend fun letGo(entry: WaitingEntry)

    /** Takes the offered action back while its hold lasts; the bar goes either way. */
    suspend fun undo()

    /** The Undo bar's time is over: it goes, and the action stays queued. */
    fun undoGone()
}

private class WaitingControlsOf(
    private val core: WeekCore,
) : WaitingControls {
    override fun openWaiting() {
        core.shown.update { it.copy(waitingOpen = true) }
    }

    override fun closeWaiting() {
        core.shown.update { it.copy(waitingOpen = false) }
    }

    override suspend fun letGo(entry: WaitingEntry) =
        core.lock.withLock {
            val queued = core.enqueue(Lists.letGo(entry))
            core.shown.update { it.copy(undo = UndoOffer(queued.clientActionId)) }
            core.recomputeAfterWaitingLeft()
        }

    override suspend fun undo() =
        core.lock.withLock {
            val offer = core.shown.value.undo ?: return@withLock
            core.cancel(offer.clientActionId)
            core.recompute { it.copy(undo = null, ticked = it.ticked.without(offer)) }
        }

    override fun undoGone() {
        core.shown.update { it.copy(undo = null) }
    }
}

/**
 * The Week view's state holder (plan 003 `week`; AC-30 to AC-34). The rows
 * come from [WeekModel], the waiting and expired lists from [Lists] and the
 * moved marks from [Moves] over the shown plan at `now`; actions go to
 * `enqueue` and Undo to `cancel`.
 *
 * A task moves by hand when dropped on another day or chosen in "Flyt til …",
 * also over the day's capacity. An Anchored task never moves without a yes
 * to unanchoring it first ([answerUnanchor]). Every action works out the
 * state again itself.
 */
class WeekFlow private constructor(
    private val core: WeekCore,
) : DoneControls by DoneControlsOf(core),
    WaitingControls by WaitingControlsOf(core),
    ExpiredControls by ExpiredControlsOf(core),
    MarkControls by MarkControlsOf(core) {
    constructor(
        plan: StateFlow<ShownPlan?>,
        now: () -> Now,
        enqueue: suspend (Action) -> Action,
        cancel: suspend (String) -> Boolean,
    ) : this(WeekCore(plan, now, enqueue, cancel))

    val state: StateFlow<WeekState> = core.shown.asStateFlow()

    /** Works out the week again (a new plan, or time has passed). */
    suspend fun refresh() = core.lock.withLock { core.recompute() }

    /**
     * Shows [date] in the Today layout (AC-30). The week is left: what was just ticked is in Done there, and can be
     * taken back there, so its Undo goes too (AC-39a).
     */
    fun openDay(date: LocalDate) {
        core.recompute { state ->
            val undo = state.undo?.takeIf { it !in state.ticked.values }
            state.copy(openDay = date, undo = undo)
        }
    }

    /** Back from the opened day to the week. */
    fun closeDay() {
        core.shown.update { it.copy(openDay = null) }
    }

    /** A task dropped on [toDate] (AC-31): moved by hand, or the Anchored ask. */
    suspend fun drag(
        occurrenceId: String,
        toDate: LocalDate,
    ) = core.lock.withLock { moveOrAsk(occurrenceId, toDate) }

    /** The answer to the Anchored ask: yes sends `Unanchor` and then the move; no leaves the task. */
    suspend fun answerUnanchor(yes: Boolean) =
        core.lock.withLock {
            val ask = core.shown.value.ask ?: return@withLock
            core.shown.update { it.copy(ask = null) }
            ask.answer(yes).forEach { core.enqueue(it) }
            core.recompute()
        }

    /** Opens "Flyt til …" for [row]: the week's other days. */
    fun moveChoice(row: TodayRow) {
        val days = weekDays.filter { it != row.date }
        if (days.isNotEmpty()) core.shown.update { it.copy(dayChoice = DayChoice.Move(row, days)) }
    }

    /** Opens "Sæt på en dag" for the waiting [entry]: the week's seven days. */
    fun placeChoice(entry: WaitingEntry) {
        val days = weekDays
        if (days.isNotEmpty()) core.shown.update { it.copy(dayChoice = DayChoice.Place(entry, days)) }
    }

    /** A day chosen in the open choice: a move goes the same way as a drop; a waiting task is placed by hand. */
    suspend fun chooseDay(date: LocalDate) =
        core.lock.withLock {
            val choice = core.shown.value.dayChoice ?: return@withLock
            core.shown.update { it.copy(dayChoice = null) }
            when (choice) {
                is DayChoice.Move -> {
                    moveOrAsk(choice.row.occurrenceId, date)
                }

                is DayChoice.Place -> {
                    core.enqueue(Lists.place(choice.entry, date))
                    core.recomputeAfterWaitingLeft()
                }
            }
        }

    /** Closes the day choice; nothing is sent. */
    fun closeDayChoice() {
        core.shown.update { it.copy(dayChoice = null) }
    }

    private val weekDays: List<LocalDate>
        get() =
            core.shown.value.week
                ?.days
                .orEmpty()
                .map { it.date }

    /** Call with the lock held. */
    private suspend fun moveOrAsk(
        occurrenceId: String,
        toDate: LocalDate,
    ) {
        val current = core.plan.value ?: return
        when (val move = WeekModel.drag(current, occurrenceId, toDate, core.now())) {
            is HandMove.Move -> move.actions.forEach { core.enqueue(it) }
            is HandMove.AskUnanchor -> core.shown.update { it.copy(ask = move) }
            HandMove.NoMove -> Unit
        }
        core.recompute()
    }
}
