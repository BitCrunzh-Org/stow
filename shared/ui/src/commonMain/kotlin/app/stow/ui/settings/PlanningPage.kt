package app.stow.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import app.stow.domain.UserSettings
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_ask_after
import app.stow.ui.resources.settings_ask_after_less
import app.stow.ui.resources.settings_ask_after_more
import app.stow.ui.resources.settings_auto_move
import app.stow.ui.resources.settings_cancel_near
import app.stow.ui.resources.settings_cancel_near_less
import app.stow.ui.resources.settings_cancel_near_more
import app.stow.ui.resources.settings_cancel_near_on
import app.stow.ui.resources.settings_grace
import app.stow.ui.resources.settings_grace_less
import app.stow.ui.resources.settings_grace_more
import app.stow.ui.resources.settings_late_marking
import app.stow.ui.resources.settings_late_marking_less
import app.stow.ui.resources.settings_late_marking_more
import app.stow.ui.resources.settings_look_ahead
import app.stow.ui.resources.settings_look_ahead_less
import app.stow.ui.resources.settings_look_ahead_more
import app.stow.ui.resources.settings_missed
import app.stow.ui.resources.settings_missed_end_of_day
import app.stow.ui.resources.settings_missed_except_due_today
import app.stow.ui.resources.settings_missed_rule_end_of_day
import app.stow.ui.resources.settings_missed_rule_except_due_today
import app.stow.ui.resources.settings_missed_rule_same_day
import app.stow.ui.resources.settings_missed_same_day
import app.stow.ui.resources.settings_time_zone
import app.stow.ui.resources.settings_times_of_day
import app.stow.ui.resources.setup_end
import app.stow.ui.resources.setup_start
import app.stow.ui.task.words
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The grace period buttons move it by a quarter of an hour. */
private const val GRACE_STEP_MINUTES = 15

/**
 * The planner settings (AC-41): missed tasks and the wait (AC-41a), look-ahead days, the auto-move default,
 * cancel near next repeat (days or off), ask after this many moves, late-marking days, the times of day, and the
 * time zone, which follows the phone and is only shown (AC-19).
 */
@Composable
internal fun PlanningPage(
    settings: PlanSettingsDto,
    problem: PlanSettingsProblem?,
    actions: PlanSettingsActions,
) = PlanPage(problem) {
    PlanningRows(settings, actions)
    Text(
        stringResource(Res.string.settings_time_zone, settings.timeZone),
        Modifier.padding(vertical = 16.dp).testTag(SettingsTags.TIME_ZONE),
    )
}

/**
 * The planner settings without the time zone. [askAfter] says after how many moves the user is asked, and
 * [belowTime] is below the hours of each time of day.
 */
@Composable
internal fun PlanningRows(
    settings: PlanSettingsDto,
    actions: PlanningActions,
    askAfter: @Composable (moves: Int) -> String = { pluralStringResource(Res.plurals.settings_ask_after, it, it) },
    belowTime: @Composable (PreferredTime) -> Unit = {},
) {
    MissedTasksRows(settings.missedTasks, settings.gracePeriodMinutes, actions)
    CountStepper(
        lookAheadWords,
        settings.lookAheadDays,
        SettingsTags.LOOK_AHEAD,
        actions::lookAheadDays,
    )
    SwitchRow(stringResource(Res.string.settings_auto_move), SettingsTags.AUTO_MOVE, settings.autoMove) {
        actions.autoMove(it)
    }
    CancelNear(settings.cancelNearNextRepeatDays, actions)
    val moves = settings.askAfterMoves
    Stepper(
        value = askAfter(moves),
        tag = SettingsTags.ASK_AFTER,
        less = Step(stringResource(Res.string.settings_ask_after_less)) { actions.askAfterMoves(moves - 1) },
        more = Step(stringResource(Res.string.settings_ask_after_more)) { actions.askAfterMoves(moves + 1) },
    )
    CountStepper(
        lateMarkingWords,
        settings.lateMarkingDays,
        SettingsTags.LATE_MARKING,
        actions::lateMarkingDays,
    )
    TimesOfDay(settings, actions, belowTime)
}

/**
 * When a missed task gets a new time (AC-41a): the choices with the [chosen] one, its rule in one sentence and, when
 * the choice uses it, the wait of [grace] minutes.
 */
@Composable
private fun MissedTasksRows(
    chosen: MissedTasks,
    grace: Int,
    actions: PlanningActions,
) {
    Heading(Res.string.settings_missed)
    Column(Modifier.selectableGroup()) {
        MissedTasks.entries.forEach { choice ->
            ChoiceRow(stringResource(choice.words()), SettingsTags.missedTasks(choice), chosen == choice, true) {
                actions.missedTasks(choice)
            }
        }
    }
    Text(stringResource(chosen.rule(), grace), Modifier.testTag(SettingsTags.MISSED_RULE))
    if (chosen == MissedTasks.END_OF_DAY) return
    Stepper(
        value = stringResource(Res.string.settings_grace, grace),
        tag = SettingsTags.GRACE,
        less = Step(stringResource(Res.string.settings_grace_less)) { actions.gracePeriod(grace - GRACE_STEP_MINUTES) },
        more = Step(stringResource(Res.string.settings_grace_more)) { actions.gracePeriod(grace + GRACE_STEP_MINUTES) },
    )
}

private fun MissedTasks.words(): StringResource =
    when (this) {
        MissedTasks.END_OF_DAY -> Res.string.settings_missed_end_of_day
        MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY -> Res.string.settings_missed_except_due_today
        MissedTasks.SAME_DAY -> Res.string.settings_missed_same_day
    }

/** The rule in plain words; `%1$d` is the wait in those that use it. */
private fun MissedTasks.rule(): StringResource =
    when (this) {
        MissedTasks.END_OF_DAY -> Res.string.settings_missed_rule_end_of_day
        MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY -> Res.string.settings_missed_rule_except_due_today
        MissedTasks.SAME_DAY -> Res.string.settings_missed_rule_same_day
    }

/** The words of a counted setting: the value with its count, and the two button labels. */
private class Count(
    val value: PluralStringResource,
    val less: StringResource,
    val more: StringResource,
)

private val lookAheadWords =
    Count(
        Res.plurals.settings_look_ahead,
        Res.string.settings_look_ahead_less,
        Res.string.settings_look_ahead_more,
    )

private val lateMarkingWords =
    Count(
        Res.plurals.settings_late_marking,
        Res.string.settings_late_marking_less,
        Res.string.settings_late_marking_more,
    )

private val cancelNearWords =
    Count(
        Res.plurals.settings_cancel_near,
        Res.string.settings_cancel_near_less,
        Res.string.settings_cancel_near_more,
    )

@Composable
private fun CountStepper(
    words: Count,
    count: Int,
    tag: String,
    report: (Int) -> Unit,
) {
    Stepper(
        value = pluralStringResource(words.value, count, count),
        tag = tag,
        less = Step(stringResource(words.less)) { report(count - 1) },
        more = Step(stringResource(words.more)) { report(count + 1) },
    )
}

/** The on/off switch and, while on, the number of days; switched on again it starts at the default days. */
@Composable
private fun CancelNear(
    days: Int?,
    actions: PlanningActions,
) {
    SwitchRow(stringResource(Res.string.settings_cancel_near_on), SettingsTags.CANCEL_NEAR_ON, days != null) { on ->
        actions.cancelNearNextRepeat(if (on) UserSettings.DEFAULT.cancelNearNextRepeatDays ?: 1 else null)
    }
    days ?: return
    CountStepper(
        cancelNearWords,
        days,
        SettingsTags.CANCEL_NEAR,
        actions::cancelNearNextRepeat,
    )
}

@Composable
private fun TimesOfDay(
    settings: PlanSettingsDto,
    actions: PlanningActions,
    belowTime: @Composable (PreferredTime) -> Unit,
) {
    Heading(Res.string.settings_times_of_day)
    val times = settings.timesOfDay
    listOf(
        PreferredTime.MORNING to times.morning,
        PreferredTime.AFTERNOON to times.afternoon,
        PreferredTime.EVENING to times.evening,
    ).forEach { (part, range) ->
        TimeOfDay(part, range, actions)
        belowTime(part)
    }
}

@Composable
private fun TimeOfDay(
    part: PreferredTime,
    range: TimeRangeDto,
    actions: PlanningActions,
) {
    val name = stringResource(part.words())
    Text(name, Modifier.padding(top = 8.dp))
    val look =
        RangeLook(
            Res.string.setup_start,
            Res.string.setup_end,
            SettingsTags.timeOfDayStart(part),
            SettingsTags.timeOfDayEnd(part),
        )
    RangeSteppers(range.start, range.end, name, look) { start, end -> actions.timeOfDay(part, start, end) }
}
