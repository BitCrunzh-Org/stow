package app.stow.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stow.planner.LoadLevel
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_show_calendar
import app.stow.ui.resources.today_show_list
import app.stow.ui.text.plainWords
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** How much of the load bar a day with room left fills; a full or over day fills all of it. */
private const val ROOM_LEFT_FILL = 0.5f

/** The switch at the top of the Today view (AC-26): Liste or Kalender, each a selectable tab. */
@Composable
internal fun ListCalendarSwitch(
    calendarShown: Boolean,
    actions: TodayActions,
) {
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SwitchChoice(Res.string.today_show_list, !calendarShown, TodayTags.SHOW_LIST, Modifier.weight(1f)) {
            actions.showCalendar(false)
        }
        SwitchChoice(Res.string.today_show_calendar, calendarShown, TodayTags.SHOW_CALENDAR, Modifier.weight(1f)) {
            actions.showCalendar(true)
        }
    }
}

@Composable
private fun SwitchChoice(
    text: StringResource,
    selected: Boolean,
    tag: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .testTag(tag)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(text),
            color = if (selected) colors.onSecondaryContainer else colors.onSurface,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
    }
}

/** The thin day load bar (AC-27) with its level in words, read as one item by a screen reader. */
@Composable
internal fun LoadBar(level: LoadLevel) {
    val colors = MaterialTheme.colorScheme
    val (fill, color) =
        when (level) {
            LoadLevel.ROOM_LEFT -> ROOM_LEFT_FILL to colors.primary
            LoadLevel.FULL -> 1f to colors.tertiary
            LoadLevel.OVER -> 1f to colors.error
        }
    Row(
        Modifier.fillMaxWidth().testTag(TodayTags.LOAD).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.surfaceVariant),
        ) {
            Box(Modifier.fillMaxWidth(fill).fillMaxHeight().background(color))
        }
        Text(stringResource(level.plainWords()), style = MaterialTheme.typography.labelMedium)
    }
}
