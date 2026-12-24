package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperPlanState
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_settings_saved
import app.stow.ui.resources.setup_save
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.page
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What came of the changes on the open page, always in sight below it; [shown] is null in other areas. */
@Composable
internal fun SettingsBar(
    settings: HelperSettings,
    shown: HelperPlanState.Shown?,
    isWide: Boolean,
) {
    if (!settings.isOpen || shown == null) return
    when (settings.tabAmong(shown.settingsPages())) {
        SettingsPage.DAYS -> SaveBar(settings.days, isWide)
        SettingsPage.PLANNING -> SaveBar(settings.planning, isWide)
        SettingsPage.VIEWS -> SavedBar(settings.views.changes, isWide)
        SettingsPage.REMINDERS, SettingsPage.FOLLOW_UP -> SavedBar(settings.reminders.changes, isWide)
        SettingsPage.BUSY, SettingsPage.HELPERS, SettingsPage.ACCOUNT, null -> Unit
    }
}

@Composable
private fun SaveBar(
    settings: SavedTogether<*>,
    isWide: Boolean,
) = BottomBar(settings.problem, settings.isSaved, isWide) {
    Button(onClick = settings::save, modifier = Modifier.testTag(HelperTags.SETTINGS_SAVE)) {
        Text(stringResource(Res.string.setup_save))
    }
}

/** Without a Save; not there until something is tapped. */
@Composable
internal fun SavedBar(
    settings: SavedAtOnce<*>,
    isWide: Boolean,
) {
    if (settings.isSending || settings.isSaved || settings.problem != null) {
        BottomBar(settings.problem, settings.isSaved, isWide) {}
    }
}

@Composable
private fun BottomBar(
    problem: StringResource?,
    isSaved: Boolean,
    isWide: Boolean,
    button: @Composable () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            HorizontalDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isWide) 24.dp else 16.dp, vertical = 8.dp)
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    SendProblem(problem)
                    if (isSaved) {
                        Text(
                            stringResource(Res.string.helper_settings_saved),
                            Modifier.testTag(HelperTags.SETTINGS_SAVED).isReadOut(),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
                button()
            }
        }
    }
}
