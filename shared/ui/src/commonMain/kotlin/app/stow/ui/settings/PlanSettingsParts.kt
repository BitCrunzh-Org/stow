package app.stow.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_add
import app.stow.ui.resources.ic_remove
import app.stow.ui.resources.settings_end_earlier
import app.stow.ui.resources.settings_end_later
import app.stow.ui.resources.settings_start_earlier
import app.stow.ui.resources.settings_start_later
import app.stow.ui.text.plainWords
import app.stow.ui.today.hourMinute
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Time buttons move a time by half an hour, kept within the day. */
private const val TIME_STEP_MINUTES = 30
private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR
private const val LAST_MINUTE_OF_DAY = 23 * MINUTES_PER_HOUR + TIME_STEP_MINUTES

/** This time moved by [steps] half hours, kept within the day. */
internal fun LocalTime.shifted(steps: Int): LocalTime {
    val minutes = (hour * MINUTES_PER_HOUR + minute + steps * TIME_STEP_MINUTES).coerceIn(0, LAST_MINUTE_OF_DAY)
    return LocalTime(minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
}

/** This time moved by [steps] half hours, on over midnight. */
internal fun LocalTime.shiftedOverMidnight(steps: Int): LocalTime {
    val minutes = (hour * MINUTES_PER_HOUR + minute + steps * TIME_STEP_MINUTES).mod(MINUTES_PER_DAY)
    return LocalTime(minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
}

/** One icon button of a [Stepper]: its screen reader [label] and what it does. */
internal class Step(
    val label: String,
    val onClick: () -> Unit,
)

/**
 * A [value] tagged [tag] with a minus (earlier) button tagged `less(tag)` and a plus (later) button tagged
 * `more(tag)`, each labelled for screen readers (AC-43).
 */
@Composable
internal fun Stepper(
    value: String,
    tag: String,
    less: Step,
    more: Step,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = less.onClick, modifier = Modifier.testTag(SettingsTags.less(tag))) {
            Icon(painterResource(Res.drawable.ic_remove), contentDescription = less.label)
        }
        Text(value, Modifier.weight(1f).testTag(tag), textAlign = TextAlign.Center)
        IconButton(onClick = more.onClick, modifier = Modifier.testTag(SettingsTags.more(tag))) {
            Icon(painterResource(Res.drawable.ic_add), contentDescription = more.label)
        }
    }
}

/** The words and tags of a [RangeSteppers]: the value words (`%1$s` is the time) and the value tags. */
internal class RangeLook(
    val startWords: StringResource,
    val endWords: StringResource,
    val startTag: String,
    val endTag: String,
)

/**
 * Steppers for the start and the end of the range from [start] to [end], each moved by half an hour; [name]
 * (as a weekday or a time of day) goes in the button labels, and [report] gets the whole new range. [shift] moves a
 * time by a number of half hours.
 */
@Composable
internal fun RangeSteppers(
    start: LocalTime,
    end: LocalTime,
    name: String,
    look: RangeLook,
    shift: LocalTime.(Int) -> LocalTime = LocalTime::shifted,
    report: (LocalTime, LocalTime) -> Unit,
) {
    Stepper(
        value = stringResource(look.startWords, start.format(hourMinute)),
        tag = look.startTag,
        less = Step(stringResource(Res.string.settings_start_earlier, name)) { report(start.shift(-1), end) },
        more = Step(stringResource(Res.string.settings_start_later, name)) { report(start.shift(1), end) },
    )
    Stepper(
        value = stringResource(look.endWords, end.format(hourMinute)),
        tag = look.endTag,
        less = Step(stringResource(Res.string.settings_end_earlier, name)) { report(start, end.shift(-1)) },
        more = Step(stringResource(Res.string.settings_end_later, name)) { report(start, end.shift(1)) },
    )
}

/** A plan-settings page: a plain column, so every row is in place, with the [problem] on top. It does not scroll. */
@Composable
internal fun PlanPage(
    problem: PlanSettingsProblem?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ProblemLine(problem)
        content()
    }
}

/** Why the last change was not sent, in plain words, read out when it appears. */
@Composable
internal fun ProblemLine(problem: PlanSettingsProblem?) {
    problem ?: return
    Text(
        stringResource(problem.plainWords()),
        Modifier.padding(top = 8.dp).testTag(SettingsTags.PROBLEM).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
    )
}
