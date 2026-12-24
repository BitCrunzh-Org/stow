package app.stow.ui.helper

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.PlanSettingsDto
import app.stow.api.helper.HelperBusyDto
import app.stow.client.helper.HelperPlanState
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_ask_back
import app.stow.ui.resources.helper_busy_only_user
import app.stow.ui.resources.helper_settings_ask_after
import app.stow.ui.resources.helper_settings_gone
import app.stow.ui.resources.helper_settings_of
import app.stow.ui.resources.helper_settings_of_s
import app.stow.ui.resources.helper_settings_open_task_reminders
import app.stow.ui.resources.settings_page_busy
import app.stow.ui.resources.settings_title
import app.stow.ui.settings.BusyEditor
import app.stow.ui.settings.BusyPage
import app.stow.ui.settings.BusyWords
import app.stow.ui.settings.DaySettings
import app.stow.ui.settings.FollowUpRows
import app.stow.ui.settings.PlanSettingsProblem
import app.stow.ui.settings.PlanningRows
import app.stow.ui.settings.ProblemLine
import app.stow.ui.settings.ReminderRows
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.ViewSettingsRows
import app.stow.ui.settings.ViewSettingsState
import app.stow.ui.settings.label
import app.stow.ui.settings.page
import app.stow.ui.text.dayName
import kotlinx.datetime.DayOfWeek
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The least width in which a day's steppers can be read. */
private val DAY_WIDTH = 270.dp
private val DAY_GAP = 16.dp

/** Opens the settings; the focus comes back here after them (AC-44). */
@Composable
internal fun SettingsButton(settings: HelperSettings) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (settings.takesFocus()) focus.requestFocus() }
    OutlinedButton(
        onClick = settings::open,
        modifier = Modifier.focusRequester(focus).testTag(HelperTags.SETTINGS_OPEN),
    ) {
        Text(stringResource(Res.string.settings_title))
    }
}

/**
 * The user's settings in place of the plan (slice 005 AC-33): those of the phone's pages the helper may change. When
 * there are none any more, it says so instead.
 */
@Composable
internal fun SettingsOfUser(
    settings: HelperSettings,
    shown: HelperPlanState.Shown,
) {
    val nickname = shown.connection.nickname.orEmpty()
    val pages = shown.settingsPages()
    val tab = settings.tabAmong(pages)
    Column(Modifier.testTag(HelperTags.SETTINGS), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            TextButton(
                onClick = settings::close,
                modifier = Modifier.testTag(HelperTags.SETTINGS_BACK),
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(stringResource(Res.string.helper_ask_back))
            }
            PageHeading(ownedBy(nickname, Res.string.helper_settings_of, Res.string.helper_settings_of_s))
        }
        if (tab == null) {
            Text(
                stringResource(Res.string.helper_settings_gone),
                Modifier.testTag(HelperTags.SETTINGS_GONE).isReadOut(),
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            Tabs(settings, pages, tab)
            SettingsOf(tab, settings, shown, nickname)
        }
    }
}

@Composable
private fun SettingsOf(
    tab: SettingsPage,
    settings: HelperSettings,
    shown: HelperPlanState.Shown,
    nickname: String,
) {
    val ofPlan = shown.plan.planSettings ?: return
    when (tab) {
        SettingsPage.DAYS -> {
            Days(settings.days, settings.days.onto(ofPlan, shown))
        }

        SettingsPage.BUSY -> {
            BusyTime(settings.busy, ofPlan, shown.plan.busy.filterNot { it.mayChange }, nickname)
        }

        SettingsPage.PLANNING -> {
            SettingsPanel { Planning(settings.planning, settings.planning.onto(ofPlan, shown), nickname) }
        }

        SettingsPage.VIEWS -> {
            val views = settings.views
            val chosen = views.changes.onto(shown.plan.viewSettings, shown)
            SettingsPanel { ViewSettingsRows(ViewSettingsState(chosen, views.detailsView), views) }
        }

        SettingsPage.REMINDERS, SettingsPage.FOLLOW_UP -> {
            val reminders = settings.reminders
            val chosen = reminders.changes.onto(shown.plan.reminderSettings ?: return, shown)
            SettingsPanel {
                if (tab == SettingsPage.FOLLOW_UP) {
                    FollowUpRows(chosen.followUp, reminders)
                } else {
                    val openTasks = stringResource(Res.string.helper_settings_open_task_reminders, nickname)
                    ReminderRows(chosen, reminders, openTasks)
                }
            }
        }

        // The user's own, which no permission gives.
        SettingsPage.HELPERS, SettingsPage.ACCOUNT -> {}
    }
}

/** One of the phone's pages in a box. Its name is on the chosen tab, and the page has headings of its own. */
@Composable
private fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) =
    Panel(title = null, below = null, Modifier.widthIn(max = PAGE_WIDTH)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }

@Composable
private fun Planning(
    planning: HelperPlanning,
    settings: PlanSettingsDto,
    nickname: String,
) = PlanningRows(
    settings,
    planning,
    askAfter = { pluralStringResource(Res.plurals.helper_settings_ask_after, it, it, nickname) },
    belowTime = { if (it == planning.problemAt) ProblemLine(PlanSettingsProblem.END_NOT_AFTER_START) },
)

/** The [pages]; the [chosen] one takes the focus when what had it is gone. */
@Composable
private fun Tabs(
    settings: HelperSettings,
    pages: List<SettingsPage>,
    chosen: SettingsPage,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (settings.takesFocus()) focus.requestFocus() }
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        pages.forEach { page ->
            val isChosen = page == chosen
            FilterChip(
                selected = isChosen,
                onClick = { settings.choose(page) },
                label = { Text(stringResource(page.label())) },
                modifier =
                    Modifier
                        .then(if (isChosen) Modifier.focusRequester(focus) else Modifier)
                        .testTag(SettingsTags.page(page))
                        .semantics { role = Role.Tab },
            )
        }
    }
}

/** A box for each weekday, as many beside each other as there is room for. */
@Composable
private fun Days(
    days: HelperDays,
    settings: PlanSettingsDto,
) {
    BoxWithConstraints {
        val columns = ((maxWidth + DAY_GAP) / (DAY_WIDTH + DAY_GAP)).toInt().coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(DAY_GAP)) {
            DayOfWeek.entries.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(DAY_GAP)) {
                    row.forEach { day ->
                        Panel(stringResource(day.dayName()), below = null, Modifier.weight(1f)) {
                            DaySettings(settings, day, days)
                            if (day == days.problemAt) ProblemLine(PlanSettingsProblem.END_NOT_AFTER_START)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** The busy time the helper can change, or its editor, and that which only the user can ([locked]). */
@Composable
private fun BusyTime(
    busy: HelperBusyTime,
    settings: PlanSettingsDto,
    locked: List<HelperBusyDto>,
    nickname: String,
) {
    Panel(stringResource(Res.string.settings_page_busy), below = null, Modifier.widthIn(max = PAGE_WIDTH)) {
        val draft = busy.draft
        if (draft != null) {
            BusyEditor(draft, busy.invalid, busy, hasPrivate = false) { SendProblem(busy.problem) }
        } else {
            BusyPage(settings, draft = null, problem = null, busy, belowBlock = { HorizontalDivider() }) {
                locked.forEach { LockedBusy(it, nickname) }
            }
        }
    }
}

/** Private busy time: only when it is, and who can change it (AC-17). */
@Composable
private fun LockedBusy(
    block: HelperBusyDto,
    nickname: String,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag(HelperTags.BUSY_LOCKED)
            .background(MaterialTheme.colorScheme.background, RoundedCornerShape(10.dp))
            .padding(12.dp),
    ) {
        BusyWords(block.title, block.days, block.start, block.end)
        QuietText(stringResource(Res.string.helper_busy_only_user, nickname))
    }
}
