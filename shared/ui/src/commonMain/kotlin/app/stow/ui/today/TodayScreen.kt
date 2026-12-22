package app.stow.ui.today

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.ui.next.PostponeActions
import app.stow.ui.next.PostponeSheetView
import app.stow.ui.next.UndoBar
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.today_any_time
import app.stow.ui.resources.today_at_set_times
import app.stow.ui.resources.today_done
import app.stow.ui.resources.today_done_heading
import app.stow.ui.resources.today_earlier_not_marked
import app.stow.ui.resources.today_mark_done
import app.stow.ui.resources.today_now
import app.stow.ui.resources.today_skip_earlier
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format.char
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How far a row must be swiped from the end to open Postpone. */
private val SWIPE_DISTANCE = 56.dp

internal val hourMinute =
    LocalTime.Format {
        hour()
        char(':')
        minute()
    }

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
    /** The round tick: Done, also late on a row of "Earlier, not marked" (AC-40). */
    fun tick(row: TodayRow)

    /** A tap on the task: the app opens the task sheet (AC-37). */
    fun openTask(row: TodayRow)

    fun postpone(row: TodayRow)

    /** Skip on a row of "Earlier, not marked" (AC-40). */
    fun skipEarlier(row: TodayRow)
}

/** What the Today view reports; [TodayFlow] and [PushScreenFlow] do the work. */
interface TodayActions :
    PostponeActions,
    PushActions,
    TodayRowActions {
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
 * The Today view (AC-25 … AC-29, with AC-24 and AC-39): the list/calendar switch and the load bar at the
 * top (see [DayContent] and [TodayCalendarView]); the list has the groups Now,
 * At set times, Any time today, Done and "Earlier, not marked" (the last two
 * folded with a count; an empty group has no heading; busy rows among At set times while Busy time is on,
 * AC-35), each open row with a
 * round tick, the task sheet on a tap (AC-37) and Postpone on a swipe from
 * the end or as a screen reader action, each earlier row with the tick and
 * Skip (AC-40); "Push the rest of today" at the bottom with the push's Undo; the
 * Postpone sheet, the push screen and the Undo bar over it. Stateless; shows
 * [state] and [push] and reports taps to [actions].
 */
@Composable
fun TodayScreen(
    state: TodayState,
    push: PushScreenState,
    actions: TodayActions,
) {
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.today?.let { today -> DayContent(today, state, actions) }
            PushControls(state.today?.showPush == true, push, actions)
        }
        state.undo?.let { offer ->
            UndoBar(offer, TodayTags.UNDO, actions::undo, actions::undoGone, Modifier.align(Alignment.BottomCenter))
        }
        state.postpone?.let { sheet -> PostponeSheetView(sheet, state.problem, actions) }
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

@Composable
private fun Groups(
    today: Today,
    state: TodayState,
    actions: TodayActions,
) {
    val look = RowLook(today.details, state.marks)
    today.now?.let { row ->
        Heading(stringResource(Res.string.today_now), TodayTags.GROUP_NOW)
        OpenRow(row, look, actions)
    }
    val busy = today.busy.takeIf { today.details.busyTime }.orEmpty()
    if (today.atSetTimes.isNotEmpty() || busy.isNotEmpty()) {
        Heading(stringResource(Res.string.today_at_set_times), TodayTags.GROUP_AT_SET_TIMES)
        SetTimeRows(today.atSetTimes, busy, look) { OpenRow(it, look, actions) }
    }
    if (today.anyTime.isNotEmpty()) {
        Heading(stringResource(Res.string.today_any_time), TodayTags.GROUP_ANY_TIME)
        today.anyTime.forEach { OpenRow(it, look, actions) }
    }
    if (today.done.isNotEmpty()) {
        val count = today.done.size
        FoldHeading(
            if (today.details.doneCount) {
                pluralStringResource(Res.plurals.today_done, count, count)
            } else {
                stringResource(Res.string.today_done_heading)
            },
            TodayTags.GROUP_DONE,
            actions::toggleDone,
        )
        if (state.doneOpen) today.done.forEach { PlainRow(it, look) }
    }
    if (today.earlierNotMarked.isNotEmpty()) {
        val count = today.earlierNotMarked.size
        FoldHeading(
            pluralStringResource(Res.plurals.today_earlier_not_marked, count, count),
            TodayTags.GROUP_EARLIER,
            actions::toggleEarlier,
        )
        if (state.earlierOpen) today.earlierNotMarked.forEach { EarlierRow(it, look, actions) }
    }
}

@Composable
private fun Heading(
    text: String,
    tag: String,
) {
    Text(
        text,
        Modifier.padding(top = 8.dp).testTag(tag).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

/** A heading that folds its group on a tap. */
@Composable
private fun FoldHeading(
    text: String,
    tag: String,
    onToggle: () -> Unit,
) {
    Text(
        text,
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
            .clickable(onClick = onToggle)
            .semantics { heading() }
            .padding(top = 12.dp),
        style = MaterialTheme.typography.titleMedium,
    )
}

/**
 * A Planned row of today: the round tick, the title and its time; a tap opens the task sheet (AC-37);
 * Postpone on a swipe or as an action.
 */
@Composable
private fun OpenRow(
    row: TodayRow,
    look: RowLook,
    actions: TodayActions,
) {
    val postponeLabel = stringResource(Res.string.next_postpone)
    val fromEnd = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(TodayTags.row(row.occurrenceId))
            .semantics(mergeDescendants = true) {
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
            }.clickable { actions.openTask(row) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Tick(row, actions)
        RowText(row, look)
    }
}

/** A row in Done: shown only. */
@Composable
private fun PlainRow(
    row: TodayRow,
    look: RowLook,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 56.dp)
            .testTag(TodayTags.row(row.occurrenceId))
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(row, look)
    }
}

/** A row of "Earlier, not marked" (AC-40): the round tick marks it done late, Skip skips it. */
@Composable
private fun EarlierRow(
    row: TodayRow,
    look: RowLook,
    actions: TodayActions,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(TodayTags.row(row.occurrenceId))
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Tick(row, actions)
        RowText(row, look)
        TextButton(
            onClick = { actions.skipEarlier(row) },
            modifier = Modifier.testTag(TodayTags.skip(row.occurrenceId)),
        ) {
            Text(stringResource(Res.string.today_skip_earlier))
        }
    }
}

/** The round tick that marks [row] done, labelled with its title. */
@Composable
private fun Tick(
    row: TodayRow,
    actions: TodayActions,
) {
    val label = stringResource(Res.string.today_mark_done, row.title)
    Box(
        Modifier
            .size(48.dp)
            .testTag(TodayTags.tick(row.occurrenceId))
            .clip(CircleShape)
            .clickable { actions.tick(row) }
            .semantics {
                contentDescription = label
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(24.dp).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
    }
}
