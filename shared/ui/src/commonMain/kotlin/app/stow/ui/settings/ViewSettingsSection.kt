package app.stow.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.client.views.ViewPrefs
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_calendar
import app.stow.ui.resources.settings_details
import app.stow.ui.resources.settings_show_view
import app.stow.ui.resources.settings_start_view
import app.stow.ui.resources.settings_subtask_progress
import app.stow.ui.resources.settings_views
import app.stow.ui.text.label
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The view settings (AC-21, AC-35): the start view (only shown views can be picked), a Show switch for Today
 * and for Week, the calendar switch, the choice of the view whose detail switches are listed, those switches
 * in table order, and a live preview of that view ([ViewPreview]). A plain scrolling column, not a lazy list,
 * so every row is in place. Stateless; shows [state] and reports taps to [actions].
 */
@Composable
fun ViewSettingsSection(
    state: ViewSettingsState,
    actions: ViewSettingsActions,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ViewSettingsRows(state, actions)
    }
}

/** All of the view settings, without a page of their own around them. */
@Composable
internal fun ViewSettingsRows(
    state: ViewSettingsState,
    actions: ViewSettingsActions,
) {
    val settings = state.settings
    val visible = ViewPrefs.visibleViews(settings)
    Heading(Res.string.settings_start_view)
    Column(Modifier.selectableGroup()) {
        AppViewDto.entries.forEach { view ->
            ChoiceRow(
                text = stringResource(view.label()),
                tag = SettingsTags.startView(view),
                selected = ViewPrefs.startView(settings) == view,
                enabled = view in visible,
            ) { actions.startView(view) }
        }
    }
    Heading(Res.string.settings_views)
    listOf(AppViewDto.TODAY, AppViewDto.WEEK).forEach { view ->
        SwitchRow(
            text = stringResource(Res.string.settings_show_view, stringResource(view.label())),
            tag = SettingsTags.shown(view),
            on = view in visible,
        ) { actions.shown(view, it) }
    }
    SwitchRow(stringResource(Res.string.settings_calendar), SettingsTags.CALENDAR, settings.calendarOn) {
        actions.calendar(it)
    }
    val progressOn = settings.subtaskProgress
    SwitchRow(stringResource(Res.string.settings_subtask_progress), SettingsTags.SUBTASK_PROGRESS, progressOn) {
        actions.subtaskProgress(it)
    }
    DetailSwitches(state, actions)
}

/** The choice of view, its detail switches and its preview. */
@Composable
private fun DetailSwitches(
    state: ViewSettingsState,
    actions: ViewSettingsActions,
) {
    val view = state.detailsView
    Heading(Res.string.settings_details)
    Column(Modifier.selectableGroup()) {
        AppViewDto.entries.forEach { choice ->
            ChoiceRow(
                text = stringResource(choice.label()),
                tag = SettingsTags.detailsOf(choice),
                selected = choice == view,
                enabled = true,
            ) { actions.detailsOf(choice) }
        }
    }
    detailsOf(view).forEach { detail ->
        val on = state.settings.isOn(view, detail)
        SwitchRow(stringResource(detail.label()), SettingsTags.detail(view, detail), on) {
            actions.detail(view, detail, it)
        }
    }
    ViewPreview(state.settings, view)
}

@Composable
internal fun Heading(text: StringResource) {
    Text(
        stringResource(text),
        Modifier.padding(top = 16.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

/** A radio choice with its words, tapped as one row. */
@Composable
internal fun ChoiceRow(
    text: String,
    tag: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(text, Modifier.padding(start = 8.dp))
    }
}

/** A switch with its words, tapped as one row; one that is not [enabled] stays as it is. */
@Composable
internal fun SwitchRow(
    text: String,
    tag: String,
    on: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}
