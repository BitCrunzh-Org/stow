package app.stow.ui.helper

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperTaskFilter
import app.stow.client.helper.HelperTaskList
import app.stow.client.helper.HelperTaskLists
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_detail_type
import app.stow.ui.resources.helper_filter_clear
import app.stow.ui.resources.helper_tasks_all
import app.stow.ui.resources.helper_tasks_expired
import app.stow.ui.resources.helper_tasks_waiting
import app.stow.ui.resources.task_form_priority
import app.stow.ui.text.plainWords
import app.stow.ui.week.FilterChoice
import app.stow.ui.week.toggled
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val CHIP_GAP = 8.dp

/**
 * Which list shows, and the phone's filter by type and priority: side by side on a wide page, else one line each
 * that scrolls sideways. The button that clears the filter is there while it is on.
 */
@Composable
internal fun TaskFilters(
    list: HelperTaskList,
    all: HelperTaskLists,
    filter: HelperTaskFilter,
    isWide: Boolean,
    onList: (HelperTaskList) -> Unit,
    onFilter: (HelperTaskFilter) -> Unit,
) {
    val first = remember { FocusRequester() }
    val clear: @Composable () -> Unit = {
        if (filter.isOn) {
            ClearButton {
                onFilter(HelperTaskFilter())
                // The button goes away, so the keyboard needs a place to go on from.
                first.requestFocus()
            }
        }
    }
    Column {
        // At the end of this line on a wide page, so that the lists stay where they are when it comes and goes.
        Row(verticalAlignment = Alignment.CenterVertically) {
            ListChoices(list, all, Modifier.weight(1f), onList)
            if (isWide) clear()
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            FilterLine(Res.string.helper_detail_type, isWide) {
                TaskType.entries.forEachIndexed { index, type ->
                    val modifier = if (index == 0) Modifier.focusRequester(first) else Modifier
                    FilterChoice(type.plainWords(), type in filter.types, HelperTags.filterType(type), modifier) {
                        onFilter(filter.copy(types = filter.types.toggled(type)))
                    }
                }
            }
            FilterLine(Res.string.task_form_priority, isWide) {
                Priority.entries.forEach { priority ->
                    val isChosen = priority in filter.priorities
                    FilterChoice(priority.plainWords(), isChosen, HelperTags.filterPriority(priority)) {
                        onFilter(filter.copy(priorities = filter.priorities.toggled(priority)))
                    }
                }
            }
        }
        if (!isWide) clear()
    }
}

@Composable
private fun ClearButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag(HelperTags.FILTER_CLEAR)) {
        Text(stringResource(Res.string.helper_filter_clear))
    }
}

/** Which list shows, each with the number of tasks in it before any filter; no waiting list without one in [all]. */
@Composable
private fun ListChoices(
    chosen: HelperTaskList,
    all: HelperTaskLists,
    modifier: Modifier,
    onChoose: (HelperTaskList) -> Unit,
) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP)) {
        ListChoice(HelperTaskList.ALL, stringResource(Res.string.helper_tasks_all), chosen, onChoose)
        all.waiting?.let {
            val words = stringResource(Res.string.helper_tasks_waiting, it.size)
            ListChoice(HelperTaskList.WAITING, words, chosen, onChoose)
        }
        val expired = stringResource(Res.string.helper_tasks_expired, all.expired.size)
        ListChoice(HelperTaskList.EXPIRED, expired, chosen, onChoose)
    }
}

@Composable
private fun ListChoice(
    list: HelperTaskList,
    words: String,
    chosen: HelperTaskList,
    onChoose: (HelperTaskList) -> Unit,
) {
    FilterChip(
        selected = list == chosen,
        onClick = { onChoose(list) },
        label = { Text(words) },
        modifier = Modifier.testTag(HelperTags.taskList(list)).semantics { role = Role.Tab },
    )
}

@Composable
private fun FilterLine(
    label: StringResource,
    isWide: Boolean,
    choices: @Composable RowScope.() -> Unit,
) {
    // The label scrolls with the choices, so that these have all the width of a narrow page.
    Row(
        if (isWide) Modifier else Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QuietText(stringResource(label), Modifier.padding(end = 12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(CHIP_GAP), content = choices)
    }
}
