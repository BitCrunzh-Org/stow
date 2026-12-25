package app.stow.ui.week

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.stow.api.WeekDetailsDto
import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.SubtaskProgress
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.ui.LocalShownToHelper
import app.stow.ui.clickableForUser
import app.stow.ui.next.AnchorIcon
import app.stow.ui.next.PriorityMark
import app.stow.ui.next.UndoBar
import app.stow.ui.next.UndoOffer
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.TaskPicture
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_energy
import app.stow.ui.resources.week_move_to
import app.stow.ui.resources.week_task_count
import app.stow.ui.resources.week_waiting
import app.stow.ui.restOfScreen
import app.stow.ui.scrollsForUser
import app.stow.ui.task.CARD_GAP
import app.stow.ui.task.CARD_SHAPE
import app.stow.ui.task.MoveButton
import app.stow.ui.task.SubtaskProgressBar
import app.stow.ui.task.TickButton
import app.stow.ui.task.TickTimes
import app.stow.ui.task.taskCard
import app.stow.ui.text.dayName
import app.stow.ui.text.plainWords
import app.stow.ui.today.hourMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How much a dragged task is lifted above the rows. */
private val DRAG_LIFT = 8.dp

/** The space between one day and the next (AC-30). */
private val DAY_GAP = 16.dp

/** The rounded band a day's heading sits on (AC-30). */
private val HEADING_SHAPE = RoundedCornerShape(8.dp)

/** What Move on a task's card and its day choice report (AC-29a, AC-31). */
interface MoveChoiceActions {
    /** "Flyt til …" on [row]: choose another day of the week. */
    fun moveChoice(row: TodayRow)

    fun chooseDay(date: LocalDate)

    fun closeDayChoice()
}

/** What the day choice and the Anchored ask report (AC-31, AC-32). */
interface DayChoiceActions : MoveChoiceActions {
    /** "Sæt på en dag" on the waiting [entry]. */
    fun placeChoice(entry: WaitingEntry)

    /** The answer to "unanchor it first?": yes moves it, no leaves it. */
    fun answerUnanchor(yes: Boolean)
}

/** What the waiting list and its Undo bar report (AC-32, AC-39). */
interface WaitingActions {
    fun openWaiting()

    fun closeWaiting()

    fun letGo(entry: WaitingEntry)

    fun undo()

    fun undoGone()
}

/** What the expired list reports (AC-33); there is no "Let it go". */
interface ExpiredActions {
    fun openExpired()

    fun closeExpired()

    /** The whole new filter after a chip was tapped. */
    fun filterExpired(filter: ExpiredFilter)

    /** "Planlæg igen" on [entry]. */
    fun replan(entry: ExpiredEntry)
}

/** What the moved mark reports (AC-34). */
interface MarkActions {
    /** A tap on the mark of occurrence [occurrenceId]. */
    fun openMark(occurrenceId: String)

    fun closeMark()

    /** Undo in the open mark. */
    fun undoMove()
}

/** What the Week view reports; [WeekFlow] does the work. */
interface WeekActions :
    DayChoiceActions,
    WaitingActions,
    ExpiredActions,
    MarkActions {
    /** A tap on a day's heading: open it in the Today layout (AC-30). */
    fun openDay(date: LocalDate)

    /** A tap on a task: the app opens the task sheet (AC-37). */
    fun openTask(row: TodayRow)

    /** The round tick on a task's card: Done (AC-29a). */
    fun done(row: TodayRow)

    /** A press on a tick that is checked: takes back that the task is done (AC-39a). */
    fun untick(row: TodayRow)

    /** The time in which the tick of [offer] keeps its task in its place is over (AC-39a). */
    fun tickGone(offer: UndoOffer)

    /** A task dropped on another day (AC-31). */
    fun drag(
        occurrenceId: String,
        toDate: LocalDate,
    )
}

/**
 * The Week view (AC-30, AC-31, AC-32): one row per day from today, each with
 * a heading (the day's name, number of tasks, load in words and birthdays; a
 * tap opens the day) and its tasks, each on a card of its own with a
 * round tick and Move (AC-29a), which open the task sheet on a tap (AC-37) and also move to another day by a long
 * press and a drag, or by "Flyt til …" for a screen reader; the "Venter (n)" line at
 * the bottom while something waits, and the "Udløbet (n)" line below it while
 * something expired (AC-33). One just ticked has only its tick to press until its time is over (AC-39a). A task the
 * planner moved carries its mark while [WeekState.marks] has it (AC-34). The waiting and expired lists, the open mark,
 * the day choice, the Anchored ask and the Undo bar go over it.
 * Stateless; shows [state] and reports taps to [actions].
 */
@Composable
fun WeekScreen(
    state: WeekState,
    actions: WeekActions,
) {
    Box(Modifier.fillMaxSize()) {
        state.week?.let { week -> Days(week, state, actions) }
        TickTimes(state.ticked, actions::tickGone)
        if (state.waitingOpen) WaitingListView(state.waiting, actions)
        if (state.expiredOpen) {
            val today =
                state.week
                    ?.days
                    ?.firstOrNull()
                    ?.date
            ExpiredListView(state.expired, state.expiredFilter, today, actions)
        }
        state.openMark?.let { mark -> MarkView(mark, actions) }
        state.dayChoice?.let { choice -> DayChoiceView(choice, actions) }
        state.ask?.let { ask -> AskView(ask, actions) }
        state.undo?.let { offer ->
            UndoBar(offer, WeekTags.UNDO, actions::undo, actions::undoGone, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Days(
    week: Week,
    state: WeekState,
    actions: WeekActions,
) {
    // Where each day's row is on the screen, so a dragged task knows which day it is dropped on.
    val dayBounds = remember { mutableStateMapOf<LocalDate, Rect>() }
    var dragFrom by remember { mutableStateOf<LocalDate?>(null) }
    val dropOn = { point: Offset -> dayBounds.entries.firstOrNull { point in it.value }?.key }
    val catalogue = rememberPictograms(week.details.icons)
    Column(Modifier.fillMaxSize()) {
        Column(
            restOfScreen()
                .fillMaxWidth()
                .scrollsForUser()
                .padding(16.dp),
            // A clear gap between days (AC-30 as changed 2026-12-22); each day's heading sits on its own band.
            verticalArrangement = Arrangement.spacedBy(DAY_GAP),
        ) {
            week.days.forEach { day ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(if (dragFrom == day.date) 1f else 0f)
                        .onGloballyPositioned { dayBounds[day.date] = it.boundsInRoot() }
                        .testTag(WeekTags.day(day.date)),
                    verticalArrangement = Arrangement.spacedBy(CARD_GAP),
                ) {
                    DayHeading(day, week.details.busyTime, actions)
                    day.rows.forEach { row ->
                        val onDragging = { dragging: Boolean -> dragFrom = if (dragging) day.date else null }
                        val id = row.occurrenceId
                        val look =
                            TaskLook(week.details, id in state.marks, catalogue, state.progress[id], id in state.ticked)
                        TaskItem(row, look, dropOn, onDragging, actions)
                    }
                }
            }
        }
        // At the bottom of the screen, below the days, so it shows without scrolling (Views "Week view").
        if (week.waitingCount > 0) WaitingLine(week.waitingCount, actions)
        if (week.expiredCount > 0) ExpiredLine(week.expiredCount, actions)
    }
}

/**
 * The day's name, count, load, birthdays and busy time while [showBusy], read as one item; a tap opens the day.
 * It sits on a calm tinted band with the day's name in bold, so it looks clearly different from the task titles
 * below it in regular text (AC-30 as changed 2026-12-22).
 */
@Composable
private fun DayHeading(
    day: WeekDay,
    showBusy: Boolean,
    actions: WeekActions,
) {
    val date = day.date
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(WeekTags.dayHeading(date))
            .clip(HEADING_SHAPE)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable { actions.openDay(date) }
            .semantics(mergeDescendants = true) { heading() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSecondaryContainer) {
            DayHeadingContent(day, showBusy)
        }
    }
}

/** What the heading of [day] shows, in the band's content colour. */
@Composable
private fun DayHeadingContent(
    day: WeekDay,
    showBusy: Boolean,
) {
    val date = day.date
    Column {
        Text(
            stringResource(day.dayOfWeek.dayName()),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            day.taskCount?.let { count ->
                Text(
                    pluralStringResource(Res.plurals.week_task_count, count, count),
                    Modifier.testTag(WeekTags.count(date)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            day.load?.let { load ->
                Text(
                    stringResource(load.plainWords()),
                    Modifier.testTag(WeekTags.load(date)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (day.birthdays.isNotEmpty()) {
            Text(
                day.birthdays.joinToString(", "),
                Modifier.testTag(WeekTags.birthdays(date)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        BusyRanges(day.busy, showBusy)
    }
}

/** A task's picture in front of its title while "Vis ikoner" is on (AC-35 "Icons"). */
private val PICTURE_SIZE = 24.dp

/**
 * What a task in a day's row shows besides its title (AC-35): the view's detail switches, whether the planner
 * [moved] it (AC-34) and the pictogram set for "Vis ikoner" (null while it loads or the switch is off). When it
 * [isTicked], as it was just marked done, only its tick can be pressed (AC-39a).
 */
private data class TaskLook(
    val details: WeekDetailsDto,
    val moved: Boolean,
    val catalogue: PictogramCatalogue?,
    val progress: SubtaskProgress? = null,
    val isTicked: Boolean = false,
)

/**
 * A task's card in its day's row: a tap opens the task sheet (AC-37); after a long press it follows the finger,
 * and dropped on another day's row ([dropOn] finds it) it reports the move; [onDragging] lifts its row
 * above the others meanwhile. When the planner moved it ([TaskLook.moved]), it carries the moved mark (AC-34).
 */
@Composable
private fun TaskItem(
    row: TodayRow,
    look: TaskLook,
    dropOn: (Offset) -> LocalDate?,
    onDragging: (Boolean) -> Unit,
    actions: WeekActions,
) {
    if (LocalShownToHelper.current) {
        TaskItemRow(row, look, actions, Modifier.semantics(mergeDescendants = true) {}.taskCard())
        return
    }
    val moveLabel = stringResource(Res.string.week_move_to)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var start by remember(row) { mutableStateOf(Offset.Zero) }
    var dragged by remember(row) { mutableStateOf(Offset.Zero) }
    var dragging by remember(row) { mutableStateOf(false) }
    val stop = {
        dragging = false
        dragged = Offset.Zero
        onDragging(false)
    }
    TaskItemRow(
        row,
        look,
        actions,
        Modifier
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(row, look.isTicked) {
                if (look.isTicked) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { at ->
                        start = at
                        dragging = true
                        onDragging(true)
                    },
                    onDragEnd = {
                        val target = dropOn(origin + start + dragged)
                        stop()
                        if (target != null && target != row.date) actions.drag(row.occurrenceId, target)
                    },
                    onDragCancel = stop,
                ) { change, amount ->
                    change.consume()
                    dragged += amount
                }
            }.zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                translationX = dragged.x
                translationY = dragged.y
            }.shadow(if (dragging) DRAG_LIFT else 0.dp, CARD_SHAPE)
            .taskCard()
            .clickable(enabled = !look.isTicked) { actions.openTask(row) }
            .semantics(mergeDescendants = true) {
                if (look.isTicked) return@semantics
                customActions =
                    listOf(
                        CustomAccessibilityAction(moveLabel) {
                            actions.moveChoice(row)
                            true
                        },
                    )
            },
    )
}

/** The card of a task with its tag, the tick and Move; [modifier] is how it looks and what else can be done with it. */
@Composable
private fun TaskItemRow(
    row: TodayRow,
    look: TaskLook,
    actions: WeekActions,
    modifier: Modifier,
) {
    val isPressed = !LocalShownToHelper.current
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(WeekTags.task(row.occurrenceId))
            .then(modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = if (isPressed) 4.dp else 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isPressed) {
            val press = { if (look.isTicked) actions.untick(row) else actions.done(row) }
            TickButton(row.title, look.isTicked, press, Modifier.testTag(WeekTags.tick(row.occurrenceId)))
        }
        TaskItemContent(row, look, Modifier.weight(1f), actions)
        if (isPressed && !row.anchored) {
            val move = Modifier.testTag(WeekTags.moveButton(row.occurrenceId))
            MoveButton(row.title, { actions.moveChoice(row) }, move, enabled = !look.isTicked)
        }
    }
}

/**
 * A task's picture while "Vis ikoner" is on, its title with the priority mark on a High task and the anchor, then its
 * time and energy, each only while its detail is on (AC-35); the moved mark after them while the planner moved it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskItemContent(
    row: TodayRow,
    look: TaskLook,
    modifier: Modifier,
    actions: WeekActions,
) {
    val details = look.details
    // The title keeps the row's width; time and energy flow below it, so large fonts never squeeze it (AC-43).
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (details.icons) TaskPicture(row, PICTURE_SIZE, WeekTags.picture(row.occurrenceId), look.catalogue)
            Text(row.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
            val high = row.priority == Priority.HIGH
            if (details.priorityMark && high) PriorityMark(WeekTags.priority(row.occurrenceId))
            if (details.anchorIcon && row.anchored) AnchorIcon()
        }
        look.progress?.let { SubtaskProgressBar(row.occurrenceId, it) }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val time = row.time?.takeIf { details.time }
            time?.let { Text(it.format(hourMinute), style = MaterialTheme.typography.bodyMedium) }
            if (details.energy) {
                Text(stringResource(Res.string.next_energy, row.energy), style = MaterialTheme.typography.bodyMedium)
            }
            if (look.moved) MovedMarkIcon(row.occurrenceId, actions, enabled = !look.isTicked)
        }
    }
}

/** "Venter (n)" below the days; a tap opens the waiting list (AC-32). */
@Composable
private fun WaitingLine(
    count: Int,
    actions: WeekActions,
) {
    Text(
        pluralStringResource(Res.plurals.week_waiting, count, count),
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(WeekTags.WAITING_LINE)
            .clickableForUser(onClick = actions::openWaiting)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.titleMedium,
    )
}
