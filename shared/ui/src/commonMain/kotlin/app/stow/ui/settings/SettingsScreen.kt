package app.stow.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.root_waiting
import app.stow.ui.resources.settings_close
import app.stow.ui.resources.settings_title
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The settings the shell's settings button opens (AC-21, AC-35, AC-41): a heading, a close button, and one tab
 * per [SettingsPage]; it opens on the view settings ([ViewSettingsSection]) and keeps the chosen page itself.
 * Otherwise stateless; shows [views], [planSettings], [account] and [reminders], reports their changes to
 * [viewActions], [planActions], [accountActions] and [reminderActions] and the close button to [onClose].
 * [helpers] is the Helpers page, which needs the server and is wired by the app (slice 005 AC-6).
 */
@Composable
fun SettingsScreen(
    views: ViewSettingsState,
    viewActions: ViewSettingsActions,
    planSettings: PlanSettingsState,
    planActions: PlanSettingsActions,
    onClose: () -> Unit,
    account: AccountState,
    accountActions: AccountActions,
    reminders: ReminderSettingsState,
    reminderActions: ReminderSettingsActions,
    helpers: @Composable () -> Unit = {},
) {
    var page by rememberSaveable(stateSaver = pageSaver) { mutableStateOf(SettingsPage.VIEWS) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.settings_title),
                    Modifier.weight(1f).testTag(SettingsTags.TITLE).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                IconButton(onClick = onClose, modifier = Modifier.testTag(SettingsTags.CLOSE)) {
                    Icon(
                        painterResource(Res.drawable.ic_close),
                        contentDescription = stringResource(Res.string.settings_close),
                    )
                }
            }
            PrimaryScrollableTabRow(selectedTabIndex = page.ordinal) {
                SettingsPage.entries.forEach { choice ->
                    Tab(
                        selected = choice == page,
                        onClick = { page = choice },
                        text = { Text(stringResource(choice.label())) },
                        modifier = Modifier.testTag(SettingsTags.page(choice)),
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (page) {
                    SettingsPage.HELPERS -> helpers()
                    SettingsPage.ACCOUNT -> AccountPage(account, accountActions)
                    SettingsPage.REMINDERS -> RemindersPage(reminders, reminderActions)
                    SettingsPage.FOLLOW_UP -> FollowUpPage(reminders, reminderActions)
                    else -> Page(page, views, viewActions, planSettings, planActions)
                }
            }
        }
    }
}

@Composable
private fun Page(
    page: SettingsPage,
    views: ViewSettingsState,
    viewActions: ViewSettingsActions,
    plan: PlanSettingsState,
    planActions: PlanSettingsActions,
) {
    if (page == SettingsPage.VIEWS) return ViewSettingsSection(views, viewActions)
    val settings = plan.settings
    if (settings == null) {
        Text(stringResource(Res.string.root_waiting), Modifier.padding(16.dp))
        return
    }
    // Each page starts at its top, and so does the busy editor.
    key(page, plan.busyDraft != null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            when (page) {
                SettingsPage.VIEWS,
                SettingsPage.REMINDERS,
                SettingsPage.FOLLOW_UP,
                SettingsPage.HELPERS,
                SettingsPage.ACCOUNT,
                -> Unit

                SettingsPage.DAYS -> DaysPage(settings, plan.problem, planActions)

                SettingsPage.BUSY -> BusyPage(settings, plan.busyDraft, plan.problem, planActions)

                SettingsPage.PLANNING -> PlanningPage(settings, plan.problem, planActions)
            }
        }
    }
}
