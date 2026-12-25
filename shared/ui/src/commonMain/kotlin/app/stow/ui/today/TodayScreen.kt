package app.stow.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.stow.client.views.DayPlace
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.ui.LocalShownToHelper
import app.stow.ui.next.PostponeActions
import app.stow.ui.next.PostponeSheetView
import app.stow.ui.next.UndoBar
import app.stow.ui.next.UndoOffer
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.today_skip_earlier
import app.stow.ui.scrollsForUser
import app.stow.ui.task.CARD_GAP
import app.stow.ui.task.MoveButton
import app.stow.ui.task.TickButton
import app.stow.ui.task.TickTimes
import app.stow.ui.task.quietTaskCard
import app.stow.ui.task.taskCard
import app.stow.ui.week.DayChoiceView
import app.stow.ui.week.MoveChoiceActions
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format.char
import org.jetbrains.compose.resources.stringResource

/** How far a row must be swiped from the end to open Postpone. */
private val SWIPE_DISTANCE = 56.dp

internal val hourMinute =
    LocalTime.Format {
        hour()
        char(':')
        minute()
    }

/** The space around what is on a card; the tick and Move have their own around their icons. */
private val CARD_PADDING = PaddingValues(horizontal = 4.dp, vertical = 8.dp)

/** What the push controls and the push screen report; [PushScreenFlow] does the work. */
interface PushActions {
    fun openPush()

    fun cancelPush()

    fun confirmPush()

    fun undoPush()

    fun pushMessageShown()
}

/** What a task's row in the Today view reports. */
interface TodayRowActions {
    /** The round tick: Done, also late in "Tidligere" (AC-25a) and on an earlier day (AC-40). */
    fun tick(row: TodayRow)

    /** A press on a tick that is checked: takes back that the task is done (AC-39a). */
    fun untick(row: TodayRow)

    /** A tap on the task: the app opens the task sheet (AC-37). */
    fun openTask(row: TodayRow)

    fun postpone(row: TodayRow)

    /** Skip on a row of "Tidligere" (AC-25a) or of an earlier day (AC-40). */
    fun skipEarlier(row: TodayRow)
}

/** What the Today view reports; [TodayFlow] and [PushScreenFlow] do the work. */
interface TodayActions :
    PostponeActions,
    PushActions,
    TodayRowActions,
    MoveChoiceActions,
    DayActions {
    /** The time in which the tick of [offer] keeps its task in its place is over (AC-39a). */
    fun tickGone(offer: UndoOffer)

    fun undo()

    fun undoGone()

    fun toggleDone()

    fun toggleEarlier()

    /** The list/calendar switch: true asks for the calendar, false for the list. */
    fun showCalendar(shown: Boolean)

    /** An empty calendar slot: add a task on [day] at [time]. */
    fun addAt(
        day: LocalDate,
        time: LocalTime,
    )
}

/**
 * The Today view (AC-25 … AC-29, with AC-24 and AC-39): the date with the arrows to other days (AC-40; see
 * [DayHeader], left out while [showsDate] is false), the list/calendar switch and the load bar at the
 * top (see [DayContent] and [TodayCalendarView]); the list has the groups "Tidligere", "Nu og senere",
 * Any time today and Done (see [Groups]; the first and last folded with a count and an arrow;
 * an empty group has no heading; busy rows among Nu og senere while Busy time is on, AC-35), each task on a
 * card of its own (AC-29a), each open one with a round tick, Move unless it is Anchored, the task sheet on a tap
 * (AC-37) and Postpone on a swipe from the end or as a screen reader action, each earlier one with Skip instead of
 * the swipe (AC-25a, AC-40), and one just ticked with only its tick to press until its time is over (AC-39a);
 * "Push the rest of today" at the bottom with the push's Undo, on today only; the Postpone sheet, the day choice of
 * Move, the push screen and the Undo bar over it. Stateless; shows [state] and [push] and reports taps to [actions].
 */
@Composable
fun TodayScreen(
    state: TodayState,
    push: PushScreenState,
    actions: TodayActions,
    showsDate: Boolean = true,
) {
    Box(Modifier.fillMaxSize()) {
        Column(
            // Another day starts at its top.
            Modifier.fillMaxSize().scrollsForUser(page = state.today?.day).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(CARD_GAP),
        ) {
            state.today?.let { today ->
                if (showsDate) DayHeader(today, actions)
                DayContent(today, state, actions)
            }
            val isToday = state.today?.let { it.place == DayPlace.TODAY } ?: true
            if (isToday) PushControls(state.today?.showPush == true, push, actions)
        }
        state.undo?.let { offer ->
            UndoBar(offer, TodayTags.UNDO, actions::undo, actions::undoGone, Modifier.align(Alignment.BottomCenter))
        }
        TickTimes(state.ticked, actions::tickGone)
        state.postpone?.let { sheet -> PostponeSheetView(sheet, state.problem, actions) }
        state.dayChoice?.let { choice -> DayChoiceView(choice, actions) }
        if (push.open) PushOverlay(push, actions)
    }
}

/**
 * The switch (only when the calendar can show), the load bar while Day load is on, then the calendar when
 * it is chosen, on in settings and has waking hours to draw (AC-26, AC-27), else the list.
 */
@Composable
private fun DayContent(
    today: Today,
    state: TodayState,
    actions: TodayActions,
) {
    val calendar = today.calendar?.takeIf { today.calendarOn }
    if (calendar != null) ListCalendarSwitch(state.calendarShown, actions)
    today.load?.let { LoadBar(it) }
    if (calendar != null && state.calendarShown) {
        TodayCalendarView(today.day, calendar, actions)
    } else {
        Groups(today, state, actions)
    }
}

/**
 * The card of a Planned task of today: the round tick, the title and its time, and Move unless it is Anchored
 * (AC-29a); a tap opens the task sheet (AC-37); Postpone on a swipe or as an action. Just ticked it has only the tick.
 */
@Composable
internal fun OpenRow(
    row: TodayRow,
    look: RowLook,
    actions: TodayActions,
) {
    if (LocalShownToHelper.current) {
        PlainRow(row, look, Modifier.taskCard())
        return
    }
    val isTicked = row.occurrenceId in look.ticked
    OpenCard(row, isTicked, actions, if (isTicked) Modifier else Modifier.postponeOnSwipe(row, actions)) {
        RowText(row, look)
    }
}

/** Postpone on a swipe from the end, or as a screen reader action. */
@Composable
private fun Modifier.postponeOnSwipe(
    row: TodayRow,
    actions: TodayActions,
): Modifier {
    val postponeLabel = stringResource(Res.string.next_postpone)
    val fromEnd = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    return semantics {
        customActions =
            listOf(
                CustomAccessibilityAction(postponeLabel) {
                    actions.postpone(row)
                    true
                },
            )
    }.pointerInput(row, fromEnd) {
        val needed = SWIPE_DISTANCE.toPx()
        var dragged = 0f
        detectHorizontalDragGestures(
            onDragStart = { dragged = 0f },
            onDragEnd = { if (dragged * fromEnd >= needed) actions.postpone(row) },
            onDragCancel = { dragged = 0f },
        ) { change, amount ->
            dragged += amount
            change.consume()
        }
    }
}

/**
 * A task's card with the tick, what [text] says of it, and Move; a tap on the rest opens the task sheet. When it
 * [isTicked], only the tick can be pressed, and everything keeps its place.
 */
@Composable
private fun OpenCard(
    row: TodayRow,
    isTicked: Boolean,
    actions: TodayActions,
    modifier: Modifier = Modifier,
    text: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(TodayTags.row(row.occurrenceId))
            .then(modifier)
            .taskCard()
            .clickable(enabled = !isTicked) { actions.openTask(row) }
            .padding(CARD_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RowTick(row, isTicked, actions)
        Box(Modifier.weight(1f)) { text() }
        if (!row.anchored) {
            val move = Modifier.testTag(TodayTags.moveButton(row.occurrenceId))
            MoveButton(row.title, { actions.moveChoice(row) }, move, enabled = !isTicked)
        }
    }
}

@Composable
private fun RowTick(
    row: TodayRow,
    isChecked: Boolean,
    actions: TodayActions,
) {
    val press = { if (isChecked) actions.untick(row) else actions.tick(row) }
    TickButton(row.title, isChecked, press, Modifier.testTag(TodayTags.tick(row.occurrenceId)))
}

/** The card of a task in Done: only shown but for its tick, which is there while it [canUntick] (AC-39a). */
@Composable
internal fun DoneRow(
    row: TodayRow,
    look: RowLook,
    canUntick: Boolean,
    actions: TodayActions,
) {
    if (LocalShownToHelper.current || !canUntick) {
        PlainRow(row, look, Modifier.quietTaskCard())
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(TodayTags.row(row.occurrenceId))
            .semantics(mergeDescendants = true) {}
            .quietTaskCard()
            .padding(CARD_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RowTick(row, isChecked = true, actions)
        Box(Modifier.weight(1f)) { RowText(row, look) }
    }
}

/** A card that is shown only, looking as [card] says: in Done, and every one shown to the helper (spec 005 AC-25). */
@Composable
internal fun PlainRow(
    row: TodayRow,
    look: RowLook,
    card: Modifier,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .testTag(TodayTags.row(row.occurrenceId))
            .semantics(mergeDescendants = true) {}
            .then(card)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        RowText(row, look)
    }
}

/**
 * A card of "Tidligere" (AC-25a) or of an earlier day's "Ikke markeret" (AC-40): the round tick marks it done late,
 * Skip below its title skips it, and Move takes it to another day (AC-29a); a tap opens the task sheet. Just ticked it
 * has only the tick.
 */
@Composable
internal fun EarlierRow(
    row: TodayRow,
    look: RowLook,
    actions: TodayActions,
) {
    if (LocalShownToHelper.current) {
        PlainRow(row, look, Modifier.taskCard())
        return
    }
    val isTicked = row.occurrenceId in look.ticked
    OpenCard(row, isTicked, actions) {
        Column {
            RowText(row, look)
            TextButton(
                onClick = { actions.skipEarlier(row) },
                modifier = Modifier.testTag(TodayTags.skip(row.occurrenceId)),
                enabled = !isTicked,
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(stringResource(Res.string.today_skip_earlier))
            }
        }
    }
}
