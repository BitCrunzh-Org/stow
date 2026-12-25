package app.stow.ui.today

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.HandMove
import app.stow.client.views.MovedMark
import app.stow.client.views.Moves
import app.stow.client.views.NextTask
import app.stow.client.views.SubtaskProgress
import app.stow.client.views.Today
import app.stow.client.views.TodayModel
import app.stow.client.views.TodayRow
import app.stow.client.views.WeekModel
import app.stow.client.views.beforeTicks
import app.stow.client.views.canUntick
import app.stow.domain.Now
import app.stow.ui.next.NextProblem
import app.stow.ui.next.PostponeOutcome
import app.stow.ui.next.PostponeSheet
import app.stow.ui.next.Postponer
import app.stow.ui.next.SnoozeKeeper
import app.stow.ui.next.UndoOffer
import app.stow.ui.task.SubtaskTicking
import app.stow.ui.task.takeTickBack
import app.stow.ui.task.without
import app.stow.ui.week.DayChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * What the Today view shows (AC-25, AC-26): [today] is null until the plan is
 * loaded; whether Done and "Tidligere" are unfolded (both start
 * folded); the open Postpone sheet, the Undo bar and a refused choice's
 * [problem], as in the Next view; [calendarShown] is the list/calendar
 * switch (the list by default), kept while the app runs; [marks] the moved
 * marks by occurrence id, empty while Today's Moved mark detail is off
 * (AC-34, AC-35); [progress] the subtask progress by occurrence id, empty
 * while "Vis fremskridt for delopgaver" is off (spec 006 AC-12);
 * [dayChoice] the open "Flyt til …" choice (AC-29a); [ticked] the tasks just
 * ticked on their cards, by occurrence id, each with the mark that waits: they
 * stay in their place until their time is over (AC-39a).
 */
data class TodayState(
    val today: Today? = null,
    val doneOpen: Boolean = false,
    val earlierOpen: Boolean = false,
    val postpone: PostponeSheet? = null,
    val undo: UndoOffer? = null,
    val problem: NextProblem? = null,
    val calendarShown: Boolean = false,
    val marks: Map<String, MovedMark> = emptyMap(),
    val progress: Map<String, SubtaskProgress> = emptyMap(),
    val dayChoice: DayChoice.Move? = null,
    val ticked: Map<String, UndoOffer> = emptyMap(),
)

/**
 * The Today list's state holder (plan 003 `today`; AC-25, with AC-24 and
 * AC-39). The groups come from [TodayModel] over the shown [plan] at [now],
 * with the task the Next view shows (leaving out this phone's snoozes) as
 * Now; actions go to [enqueue] and Undo to [cancel]. The tick sends Done
 * with an Undo bar; the Postpone sheet follows the [Postponer] rules, as in
 * the Next view. Every action works out the state again itself.
 *
 * [day] is a day opened from the Week view (AC-30): that day shows in the Today
 * layout, without arrows to other days. Without it the flow starts on today and
 * follows it past midnight, until [showDay] goes to another day (AC-40).
 */
@Suppress("TooManyFunctions") // one entry point per user action on the view, by design
class TodayFlow(
    private val plan: StateFlow<ShownPlan?>,
    private val now: () -> Now,
    private val enqueue: suspend (Action) -> Action,
    private val cancel: suspend (String) -> Boolean,
    private val snoozes: SnoozeKeeper,
    private val day: LocalDate? = null,
) {
    private val shown = MutableStateFlow(TodayState())
    private val lock = Mutex()

    /** The other day the user went to (AC-40); null follows today. */
    private var otherDay: LocalDate? = null
    private val postponer = Postponer(plan, now, enqueue, snoozes)

    val state: StateFlow<TodayState> = shown.asStateFlow()

    /** Works out the list again (a new plan, or time has passed). */
    suspend fun refresh() = lock.withLock { recompute() }

    /** Shows [date], where an arrow leads (AC-40); today's own date follows today again. */
    suspend fun showDay(date: LocalDate) = lock.withLock { goTo(date) }

    /** Back to today, which is then followed past midnight (AC-40). */
    suspend fun showToday() = lock.withLock { goTo(null) }

    /** "Tidligere" is folded each time Today opens (AC-25a), and what is open over a row of the day left closes. */
    private suspend fun goTo(date: LocalDate?) {
        otherDay = date
        recompute { it.copy(earlierOpen = false, postpone = null, problem = null, dayChoice = null) }
    }

    /**
     * The round tick: Done on [row] (AC-25, also late in "Tidligere", AC-25a, and on an earlier day, AC-40), with Undo
     * (AC-39). The task stays in its place until [tickGone]; a second tick meanwhile, as by a double tap, does nothing.
     */
    suspend fun tick(row: TodayRow) =
        lock.withLock {
            val isTicked = row.occurrenceId in shown.value.ticked
            if (!isTicked) held(NextTask.done(row), ticked = row)
        }

    /** A press on a tick that is checked, on a task just ticked or in Done: it is not done after all (AC-39a). */
    suspend fun untick(row: TodayRow) =
        lock.withLock {
            val offer = shown.value.ticked[row.occurrenceId]
            val canUntick = plan.value?.canUntick(row.occurrenceId, now()) == true
            takeTickBack(row, offer, canUntick, enqueue, cancel)
            recompute { it.copy(ticked = it.ticked - row.occurrenceId, undo = it.undo?.takeIf { bar -> bar != offer }) }
        }

    /** The time of the tick with [offer] is over: its task goes to Done (AC-39a). */
    suspend fun tickGone(offer: UndoOffer) = lock.withLock { recompute { it.copy(ticked = it.ticked.without(offer)) } }

    /** Skip on a row of "Tidligere" (AC-25a) or of an earlier day (AC-40), for its repeat date, with Undo (AC-39). */
    suspend fun skipEarlier(row: TodayRow) = lock.withLock { held(Action.MarkSkipped("", row.taskId, row.repeatDate)) }

    /** Takes the offered action back while its hold lasts; the bar goes either way. */
    suspend fun undo() =
        lock.withLock {
            val offer = shown.value.undo ?: return@withLock
            cancel(offer.clientActionId)
            recompute { it.copy(undo = null, ticked = it.ticked.without(offer)) }
        }

    /** The Undo bar's time is over: it goes, and the action stays queued. */
    fun undoGone() {
        shown.update { it.copy(undo = null) }
    }

    /** Folds or unfolds Done. */
    fun toggleDone() {
        shown.update { it.copy(doneOpen = !it.doneOpen) }
    }

    /** Folds or unfolds "Tidligere". */
    fun toggleEarlier() {
        shown.update { it.copy(earlierOpen = !it.earlierOpen) }
    }

    /** The switch at the top (AC-26): true shows the calendar, false the list. */
    fun showCalendar(shown: Boolean) {
        this.shown.update { it.copy(calendarShown = shown) }
    }

    /** Opens the Postpone sheet for [row] (a swipe, AC-25). */
    fun openPostpone(row: TodayRow) {
        val sheet = postponer.open(row) ?: return
        shown.update { it.copy(postpone = sheet, problem = null) }
    }

    /** Closes the Postpone sheet; nothing is sent. */
    fun closePostpone() {
        shown.update { it.copy(postpone = null, problem = null) }
    }

    /** Later today by [minutes] (see [Postponer.later]). */
    suspend fun later(minutes: Int) = lock.withLock { settle(postponer.later(shown.value.postpone, minutes)) }

    /** Later today until [time] (see [Postponer.pickTime]). */
    suspend fun pickTime(time: LocalTime) = lock.withLock { settle(postponer.pickTime(shown.value.postpone, time)) }

    /** Another day, or Skip today (see [Postponer.anotherDay]). */
    suspend fun anotherDay() = lock.withLock { settle(postponer.anotherDay(shown.value.postpone)) }

    /** Skip this time, with Undo. */
    suspend fun skip() = lock.withLock { settle(postponer.skip(shown.value.postpone)) }

    /** Opens "Flyt til …" for [row] (AC-29a): the week's days but its own. An Anchored task has no Move. */
    fun moveChoice(row: TodayRow) {
        if (row.anchored) return
        val days = WeekModel.days(now().date).filter { it != row.date }
        shown.update { it.copy(dayChoice = DayChoice.Move(row, days)) }
    }

    /**
     * Moves the task of the open choice to [date] by hand, as a drop in Week does. One that was anchored meanwhile
     * stays where it is.
     */
    suspend fun chooseDay(date: LocalDate) =
        lock.withLock {
            val choice = shown.value.dayChoice ?: return@withLock
            shown.update { it.copy(dayChoice = null) }
            val current = plan.value ?: return@withLock
            val move = WeekModel.drag(current, choice.row.occurrenceId, date, now())
            if (move is HandMove.Move) move.actions.forEach { enqueue(it) }
            recompute()
        }

    /** Closes the day choice; nothing is sent. */
    fun closeDayChoice() {
        shown.update { it.copy(dayChoice = null) }
    }

    /** Sends a held [action] (Done, Skip) with the Undo bar; the row [ticked] for it stays in its place. */
    private suspend fun held(
        action: Action,
        ticked: TodayRow? = null,
    ) {
        val offer = UndoOffer(enqueue(action).clientActionId)
        val more = ticked?.let { mapOf(it.occurrenceId to offer) }.orEmpty()
        recompute { it.copy(postpone = null, undo = offer, problem = null, ticked = it.ticked + more) }
    }

    private suspend fun settle(outcome: PostponeOutcome) {
        when (outcome) {
            PostponeOutcome.Ignored -> {
                Unit
            }

            PostponeOutcome.TimePassed -> {
                shown.update { it.copy(problem = NextProblem.TIME_PASSED) }
            }

            is PostponeOutcome.Made -> {
                shown.update { it.copy(postpone = null, undo = outcome.undo, problem = null) }
                recompute()
            }
        }
    }

    /** Makes [change] and works out the list, shown at once so that no task is in two places or none in between. */
    private suspend fun recompute(change: (TodayState) -> TodayState = { it }) {
        val current = plan.value
        val at = now()
        val nextId = current?.let { NextTask.of(it, at, snoozes.snoozes(it)).task?.occurrenceId }
        val progress = SubtaskTicking.progressOf(current)
        // Another day that has become today is today, and followed as such.
        otherDay = otherDay.takeIf { it != at.date }
        val date = day ?: otherDay ?: at.date
        shown.update { old ->
            val state = change(old)
            val ticked = state.ticked.keys
            val today = current?.let { arrowsIn(TodayModel.of(it, at, nextId, date, ticked)) }
            val marks = current?.let { Moves.marks(it.beforeTicks(ticked), AppViewDto.TODAY) }.orEmpty()
            state.copy(today = today, marks = marks, progress = progress)
        }
    }

    /** A day opened from Week keeps its way back to Week and has no arrows (AC-40). */
    private fun arrowsIn(today: Today) = if (day == null) today else today.copy(dayBefore = null, dayAfter = null)
}
