package app.stow.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_busy_add
import app.stow.ui.resources.settings_busy_private
import app.stow.ui.resources.settings_hours
import app.stow.ui.resources.today_busy
import app.stow.ui.text.dayName
import app.stow.ui.today.hourMinute
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/**
 * Busy time (AC-41, AC-50): the list of busy blocks, each with its title ("Optaget" without one), days, hours
 * and a Private mark, opened by a tap, and a button to add one; while a block is being edited, its editor.
 * [belowBlock] is after each of them, and [belowBlocks] between the list and the button.
 */
@Composable
internal fun BusyPage(
    settings: PlanSettingsDto,
    draft: BusyDraft?,
    problem: PlanSettingsProblem?,
    actions: BusyTimeActions,
    belowBlock: @Composable () -> Unit = {},
    belowBlocks: @Composable () -> Unit = {},
) {
    if (draft != null) {
        PlanPage(problem = null) { BusyEditor(draft, problem, actions) }
        return
    }
    PlanPage(problem) {
        settings.busy.forEachIndexed { index, block ->
            BusyRow(index, block) { actions.editBusy(index) }
            belowBlock()
        }
        belowBlocks()
        Button(
            onClick = actions::addBusy,
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag(SettingsTags.BUSY_ADD),
        ) {
            Text(stringResource(Res.string.settings_busy_add))
        }
    }
}

/** One busy block, tapped as one row. */
@Composable
private fun BusyRow(
    index: Int,
    block: BusyBlockDto,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(SettingsTags.busy(index))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        BusyWords(block.title, block.days, block.start, block.end)
        if (block.private) Text(stringResource(Res.string.settings_busy_private))
    }
}

/** What busy time is called, its days and its hours. */
@Composable
internal fun BusyWords(
    title: String?,
    days: List<DayOfWeek>,
    start: LocalTime,
    end: LocalTime,
) {
    Text(title ?: stringResource(Res.string.today_busy), style = MaterialTheme.typography.titleMedium)
    Text(
        DayOfWeek.entries
            .filter { it in days }
            .map { stringResource(it.dayName()) }
            .joinToString(", "),
    )
    Text(stringResource(Res.string.settings_hours, start.format(hourMinute), end.format(hourMinute)))
}
