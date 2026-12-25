package app.stow.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stow.client.views.DayPlace
import app.stow.client.views.Today
import app.stow.ui.LocalShownToHelper
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_expand
import app.stow.ui.resources.today_back_to_today
import app.stow.ui.resources.today_day_after
import app.stow.ui.resources.today_day_before
import app.stow.ui.resources.today_day_title
import app.stow.ui.text.dayMonth
import app.stow.ui.text.dayName
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The icon points down; turned this far it points back or forward. */
private const val BACK_DEGREES = 90f
private const val FORWARD_DEGREES = -90f

/** What is pressed is at least this wide and high. */
private val PRESSED_SIZE = 48.dp

/** What the date's arrows and "I dag" report (AC-40); [TodayFlow] does the work. */
interface DayActions {
    /** The arrow back. */
    fun dayBefore()

    /** The arrow forward. */
    fun dayAfter()

    /** "I dag", from another day. */
    fun backToToday()
}

/**
 * The top of Today (AC-40): the date between the arrows to the day before and after, and above it "I dag" on every
 * other day. "I dag" stands above the date, whose lines can differ from day to day, so it is always in the same place;
 * today keeps its room, so nothing moves under the finger on the way to another day. Shown to the helper it is the
 * date alone.
 */
@Composable
internal fun DayHeader(
    today: Today,
    actions: DayActions,
) {
    if (LocalShownToHelper.current) {
        DayTitle(today, Modifier.fillMaxWidth())
        return
    }
    val hasArrow = today.dayBefore != null || today.dayAfter != null
    if (today.place != DayPlace.TODAY) {
        BackToToday(Modifier.testTag(TodayTags.BACK_TO_TODAY), actions::backToToday)
    } else if (hasArrow) {
        Box(Modifier.alpha(0f).clearAndSetSemantics {}) { BackToToday(onClick = null) }
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DayArrow(Res.string.today_day_before, BACK_DEGREES, TodayTags.DAY_BEFORE, today.dayBefore != null) {
            actions.dayBefore()
        }
        DayTitle(today, Modifier.weight(1f))
        DayArrow(Res.string.today_day_after, FORWARD_DEGREES, TodayTags.DAY_AFTER, today.dayAfter != null) {
            actions.dayAfter()
        }
    }
}

/** "I dag" in the middle of its line; without [onClick] it can't be pressed and only takes its room. */
@Composable
private fun BackToToday(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)?,
) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        OutlinedButton(
            onClick = onClick ?: {},
            modifier = modifier.heightIn(min = PRESSED_SIZE),
            enabled = onClick != null,
        ) {
            Text(stringResource(Res.string.today_back_to_today))
        }
    }
}

/** The weekday and the date, such as "Mandag 14/12"; a screen reader says it when an arrow changes it. */
@Composable
private fun DayTitle(
    today: Today,
    modifier: Modifier,
) {
    Text(
        stringResource(
            Res.string.today_day_title,
            stringResource(today.day.dayOfWeek.dayName()),
            today.day.format(dayMonth),
        ),
        modifier
            .testTag(TodayTags.DAY_TITLE)
            .semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleLarge,
    )
}

/** An arrow named [name], its icon turned by [degrees]; without a day to go to ([isThere] false) its room is empty. */
@Composable
private fun DayArrow(
    name: StringResource,
    degrees: Float,
    tag: String,
    isThere: Boolean,
    onClick: () -> Unit,
) {
    if (!isThere) {
        Spacer(Modifier.size(PRESSED_SIZE))
        return
    }
    IconButton(onClick = onClick, modifier = Modifier.size(PRESSED_SIZE).testTag(tag)) {
        Icon(painterResource(Res.drawable.ic_expand), stringResource(name), Modifier.rotate(degrees))
    }
}
