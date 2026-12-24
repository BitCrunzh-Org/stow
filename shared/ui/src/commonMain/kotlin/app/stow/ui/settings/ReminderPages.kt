package app.stow.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.ReminderSettingsDto
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_anchored_focus
import app.stow.ui.resources.settings_bundle_earlier
import app.stow.ui.resources.settings_bundle_later
import app.stow.ui.resources.settings_bundle_time
import app.stow.ui.resources.settings_follow_up_daily
import app.stow.ui.resources.settings_follow_up_light
import app.stow.ui.resources.settings_follow_up_none
import app.stow.ui.resources.settings_gentle_repeats
import app.stow.ui.resources.settings_inexact_alarms
import app.stow.ui.resources.settings_open_task_reminders
import app.stow.ui.resources.settings_show_titles
import app.stow.ui.resources.settings_sound
import app.stow.ui.resources.settings_sound_default
import app.stow.ui.resources.settings_sound_silent
import app.stow.ui.resources.settings_sound_vibrate
import app.stow.ui.today.hourMinute
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Reminders page (spec 004 AC-3, AC-10): the AC-10 note while the phone refuses exact alarms, the time of the
 * daily bundle (moved by half an hour), gentle repeats 0 to 3, titles on the lock screen, the sound, Anchored daily
 * care through Focus / Do Not Disturb, and reminders of tasks without a time. Shows [state], reports to [actions].
 */
@Composable
internal fun RemindersPage(
    state: ReminderSettingsState,
    actions: ReminderSettingsActions,
) = ReminderPage {
    if (!state.exactAlarms) {
        Text(
            stringResource(Res.string.settings_inexact_alarms),
            Modifier.padding(top = 16.dp).testTag(SettingsTags.INEXACT_ALARMS),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    ReminderRows(state.settings, actions)
}

/** The reminder settings without the note about this phone; [openTaskWords] name the reminders without a time. */
@Composable
internal fun ReminderRows(
    settings: ReminderSettingsDto,
    actions: ReminderSettingsActions,
    openTaskWords: String = stringResource(Res.string.settings_open_task_reminders),
) {
    val time = settings.bundleTime
    Stepper(
        value = stringResource(Res.string.settings_bundle_time, time.format(hourMinute)),
        tag = SettingsTags.BUNDLE_TIME,
        less = Step(stringResource(Res.string.settings_bundle_earlier)) { actions.bundleTime(time.shifted(-1)) },
        more = Step(stringResource(Res.string.settings_bundle_later)) { actions.bundleTime(time.shifted(1)) },
    )
    Heading(Res.string.settings_gentle_repeats)
    Column(Modifier.selectableGroup()) {
        ReminderSettings.GENTLE_REPEATS.forEach { repeats ->
            ChoiceRow("$repeats", SettingsTags.gentleRepeats(repeats), settings.gentleRepeats == repeats, true) {
                actions.gentleRepeats(repeats)
            }
        }
    }
    SwitchRow(stringResource(Res.string.settings_show_titles), SettingsTags.SHOW_TITLES, settings.showTitles) {
        actions.showTitles(it)
    }
    Heading(Res.string.settings_sound)
    Column(Modifier.selectableGroup()) {
        ReminderSound.entries.forEach { sound ->
            ChoiceRow(stringResource(sound.words()), SettingsTags.sound(sound), settings.sound == sound, true) {
                actions.sound(sound)
            }
        }
    }
    val focus = settings.anchoredThroughFocus
    SwitchRow(stringResource(Res.string.settings_anchored_focus), SettingsTags.ANCHORED_FOCUS, focus) {
        actions.anchoredThroughFocus(it)
    }
    val open = settings.openTaskReminders
    SwitchRow(openTaskWords, SettingsTags.OPEN_TASK_REMINDERS, open) {
        actions.openTaskReminders(it)
    }
}

/** The Follow-up page (spec 004 AC-3): the follow-up level None, Light or Daily. */
@Composable
internal fun FollowUpPage(
    state: ReminderSettingsState,
    actions: ReminderSettingsActions,
) = ReminderPage {
    FollowUpRows(state.settings.followUp, actions, Modifier.padding(top = 16.dp))
}

/** The follow-up levels with the [chosen] one. */
@Composable
internal fun FollowUpRows(
    chosen: FollowUpLevel,
    actions: ReminderSettingsActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.selectableGroup()) {
        FollowUpLevel.entries.forEach { level ->
            ChoiceRow(stringResource(level.words()), SettingsTags.followUp(level), chosen == level, true) {
                actions.followUp(level)
            }
        }
    }
}

/** A reminder-settings page: a plain scrolling column, so every row is in place. */
@Composable
private fun ReminderPage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

private fun ReminderSound.words(): StringResource =
    when (this) {
        ReminderSound.DEFAULT -> Res.string.settings_sound_default
        ReminderSound.VIBRATE -> Res.string.settings_sound_vibrate
        ReminderSound.SILENT -> Res.string.settings_sound_silent
    }

private fun FollowUpLevel.words(): StringResource =
    when (this) {
        FollowUpLevel.NONE -> Res.string.settings_follow_up_none
        FollowUpLevel.LIGHT -> Res.string.settings_follow_up_light
        FollowUpLevel.DAILY -> Res.string.settings_follow_up_daily
    }
