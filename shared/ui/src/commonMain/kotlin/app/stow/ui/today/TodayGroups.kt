package app.stow.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.stow.client.views.DayPlace
import app.stow.client.views.Today
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_expand
import app.stow.ui.resources.today_any_time
import app.stow.ui.resources.today_done
import app.stow.ui.resources.today_done_heading
import app.stow.ui.resources.today_earlier_not_marked
import app.stow.ui.resources.today_folded
import app.stow.ui.resources.today_not_marked
import app.stow.ui.resources.today_nothing_that_day
import app.stow.ui.resources.today_unfolded
import app.stow.ui.resources.today_with_time
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The arrow of a folded group points to the side; turned this far it points down while the group is open. */
private const val OPEN_ARROW_DEGREES = 0f
private const val FOLDED_ARROW_DEGREES = -90f

/**
 * The list's groups, top to bottom (AC-25, AC-25a): "Tidligere" (folded),
 * "Nu og senere" (every task with a time, the one happening now included, with the busy rows among them
 * while Busy time is on, AC-35), Any time today and Done (folded). An empty group has no heading.
 * An earlier day has [EarlierDayGroups] instead (AC-40).
 */
@Composable
internal fun Groups(
    today: Today,
    state: TodayState,
    actions: TodayActions,
) {
    val catalogue = rememberPictograms(today.details.icons)
    val look = RowLook(today.details, state.marks, catalogue, state.progress, state.ticked.keys)
    if (today.place == DayPlace.EARLIER) {
        EarlierDayGroups(today, look, actions)
        return
    }
    EarlierGroup(today, state.earlierOpen, look, actions)
    val busy = today.busy.takeIf { today.details.busyTime }.orEmpty()
    if (today.withTime.isNotEmpty() || busy.isNotEmpty()) {
        Heading(stringResource(Res.string.today_with_time), TodayTags.GROUP_WITH_TIME)
        SetTimeRows(today.withTime, busy, look) { OpenRow(it, look, actions) }
    }
    if (today.anyTime.isNotEmpty()) {
        Heading(stringResource(Res.string.today_any_time), TodayTags.GROUP_ANY_TIME)
        today.anyTime.forEach { OpenRow(it, look, actions) }
    }
    DoneGroup(today, state.doneOpen, look, actions)
}

/** An earlier day (AC-40): "Ikke markeret", then Done, both always open; or a line that there was nothing. */
@Composable
private fun EarlierDayGroups(
    today: Today,
    look: RowLook,
    actions: TodayActions,
) {
    if (today.earlierNotMarked.isEmpty() && today.done.isEmpty()) {
        Text(
            stringResource(Res.string.today_nothing_that_day),
            Modifier.padding(top = 8.dp).testTag(TodayTags.NOTHING),
            style = MaterialTheme.typography.bodyLarge,
        )
        return
    }
    if (today.earlierNotMarked.isNotEmpty()) {
        Heading(stringResource(Res.string.today_not_marked), TodayTags.GROUP_NOT_MARKED)
        today.earlierNotMarked.forEach { EarlierRow(it, look, actions) }
    }
    if (today.done.isNotEmpty()) {
        Heading(doneWords(today), TodayTags.GROUP_DONE)
        DoneRows(today, look, actions)
    }
}

/** "Tidligere (n)", folded; open, each row can still be marked done, skipped or moved (AC-25a). */
@Composable
private fun EarlierGroup(
    today: Today,
    open: Boolean,
    look: RowLook,
    actions: TodayActions,
) {
    if (today.earlierNotMarked.isEmpty()) return
    val count = today.earlierNotMarked.size
    FoldHeading(
        pluralStringResource(Res.plurals.today_earlier_not_marked, count, count),
        Fold(TodayTags.GROUP_EARLIER, TodayTags.EARLIER_ARROW, open),
        actions::toggleEarlier,
    )
    if (open) today.earlierNotMarked.forEach { EarlierRow(it, look, actions) }
}

/** "Done (n)", or "Done" while the Done count detail is off (AC-35), folded; open, ticks can be taken back (AC-39a). */
@Composable
private fun DoneGroup(
    today: Today,
    open: Boolean,
    look: RowLook,
    actions: TodayActions,
) {
    if (today.done.isEmpty()) return
    FoldHeading(doneWords(today), Fold(TodayTags.GROUP_DONE, TodayTags.DONE_ARROW, open), actions::toggleDone)
    if (open) DoneRows(today, look, actions)
}

@Composable
private fun doneWords(today: Today): String {
    val count = today.done.size
    return if (today.details.doneCount) {
        pluralStringResource(Res.plurals.today_done, count, count)
    } else {
        stringResource(Res.string.today_done_heading)
    }
}

@Composable
private fun DoneRows(
    today: Today,
    look: RowLook,
    actions: TodayActions,
) {
    today.done.forEach { DoneRow(it, look, it.occurrenceId in today.canUntick, actions) }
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

/** A folded group's heading tag, its arrow's tag and whether it is open. */
private data class Fold(
    val tag: String,
    val arrowTag: String,
    val open: Boolean,
)

/**
 * A heading that folds its group on a tap, anywhere on its line, the arrow included. The arrow shows that
 * it opens (to the side while folded, down while open); a screen reader hears "Foldet sammen" or "Foldet ud".
 */
@Composable
private fun FoldHeading(
    text: String,
    fold: Fold,
    onToggle: () -> Unit,
) {
    val state = stringResource(if (fold.open) Res.string.today_unfolded else Res.string.today_folded)
    Row(
        Modifier
            .padding(top = 4.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(fold.tag)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                heading()
                stateDescription = state
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
        Icon(
            painterResource(Res.drawable.ic_expand),
            contentDescription = null,
            modifier =
                Modifier
                    .size(24.dp)
                    .testTag(fold.arrowTag)
                    .rotate(if (fold.open) OPEN_ARROW_DEGREES else FOLDED_ARROW_DEGREES),
        )
    }
}
