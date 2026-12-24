package app.stow.ui.helper

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperProposalDto
import app.stow.client.helper.HelperExpiredTask
import app.stow.client.helper.HelperListedTask
import app.stow.client.helper.HelperTaskFilter
import app.stow.client.helper.HelperTaskList
import app.stow.client.helper.HelperTaskLists
import app.stow.client.helper.HelperTaskStatus
import app.stow.client.helper.HelperTasksView
import app.stow.client.helper.HelperWaitingTask
import app.stow.client.helper.timeOfDay
import app.stow.domain.Now
import app.stow.domain.TimeMode
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.expired_none_match
import app.stow.ui.resources.helper_area_tasks
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.helper_tasks_about
import app.stow.ui.resources.helper_tasks_expired_about
import app.stow.ui.resources.helper_tasks_none
import app.stow.ui.resources.helper_tasks_none_expired
import app.stow.ui.resources.helper_tasks_none_waiting
import app.stow.ui.resources.helper_tasks_repeating
import app.stow.ui.resources.helper_tasks_repeating_about
import app.stow.ui.resources.helper_tasks_single
import app.stow.ui.resources.helper_waits
import app.stow.ui.resources.helper_waits_approval
import app.stow.ui.resources.next_due_today
import app.stow.ui.today.hourMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/**
 * The Tasks area (slice 005 AC-27): all shared tasks, those that wait or those that expired, by type and priority.
 * What the helper has added and the user has yet to approve is first among all tasks (AC-13).
 * While the helper may not see the waiting list (AC-20), all tasks show in its place.
 */
@Composable
internal fun TasksPage(
    plan: HelperPlan,
    now: Now,
    isWide: Boolean,
    choices: TaskChoices,
    onChoose: (TaskChoices) -> Unit,
    openTask: OpenTask?,
    onOpenTask: (OpenTask) -> Unit,
    addButton: @Composable () -> Unit,
) {
    val filter = choices.filter
    val all = remember(plan, now) { HelperTasksView.lists(plan, now) }
    val lists = remember(plan, now, filter) { HelperTasksView.lists(plan, now, filter) }
    val list = choices.list.takeUnless { it == HelperTaskList.WAITING && all.waiting == null } ?: HelperTaskList.ALL
    val catalogue = rememberPictograms(wanted = true)
    TasksHeading(addButton)
    TaskFilters(
        list = list,
        all = all,
        filter = filter,
        isWide = isWide,
        onList = { onChoose(choices.copy(list = it)) },
        onFilter = { onChoose(choices.copy(filter = it)) },
    )
    val rows = Rows(now.date, isWide, catalogue, openTask, onOpenTask)
    when (list) {
        HelperTaskList.ALL -> AllTasks(lists, rows)
        HelperTaskList.WAITING -> WaitingTasks(lists.waiting.orEmpty(), rows)
        HelperTaskList.EXPIRED -> ExpiredTasks(lists.expired, rows)
    }
    if (lists.isEmpty(list)) NoTasks(list, filter)
}

/** The heading, with the button that adds a task at its end or below it (AC-30). */
@Composable
private fun TasksHeading(addButton: @Composable () -> Unit) {
    BesideOrBelow(end = addButton, gap = 12.dp) {
        Column {
            PageHeading(stringResource(Res.string.helper_area_tasks))
            Text(
                stringResource(Res.string.helper_tasks_about),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun HelperTaskLists.isEmpty(list: HelperTaskList): Boolean =
    when (list) {
        HelperTaskList.ALL -> proposals.isEmpty() && repeating.isEmpty() && single.isEmpty()
        HelperTaskList.WAITING -> waiting.isNullOrEmpty()
        HelperTaskList.EXPIRED -> expired.isEmpty()
    }

@Composable
private fun NoTasks(
    list: HelperTaskList,
    filter: HelperTaskFilter,
) {
    val words =
        when {
            filter.isOn -> Res.string.expired_none_match
            list == HelperTaskList.WAITING -> Res.string.helper_tasks_none_waiting
            list == HelperTaskList.EXPIRED -> Res.string.helper_tasks_none_expired
            else -> Res.string.helper_tasks_none
        }
    Text(
        stringResource(words),
        Modifier.testTag(HelperTags.TASKS_NONE).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** What every row needs besides its task. */
private class Rows(
    val today: LocalDate,
    val isWide: Boolean,
    val catalogue: PictogramCatalogue?,
    val openTask: OpenTask?,
    val onOpen: (OpenTask) -> Unit,
)

@Composable
private fun AllTasks(
    lists: HelperTaskLists,
    rows: Rows,
) {
    if (lists.proposals.isNotEmpty()) {
        val title = stringResource(Res.string.helper_waits_approval)
        Panel(title, below = null, Modifier.testTag(HelperTags.PROPOSALS)) {
            WithDividers(lists.proposals, { it.id }) { ProposalRow(it, rows) }
        }
    }
    if (lists.repeating.isNotEmpty()) {
        val about = stringResource(Res.string.helper_tasks_repeating_about)
        Panel(stringResource(Res.string.helper_tasks_repeating), about) {
            WithDividers(lists.repeating, { it.task.id }) { ListedRow(it, rows) }
        }
    }
    if (lists.single.isNotEmpty()) {
        Panel(stringResource(Res.string.helper_tasks_single), below = null) {
            WithDividers(lists.single, { it.task.id }) { ListedRow(it, rows) }
        }
    }
}

@Composable
private fun WaitingTasks(
    waiting: List<HelperWaitingTask>,
    rows: Rows,
) {
    if (waiting.isEmpty()) return
    Panel(stringResource(Res.string.helper_waits), below = null) {
        WithDividers(waiting, { it.task.id to it.repeatDate }) { entry ->
            val open = OpenTask(entry.task.id, entry.repeatDate)
            val tag = HelperTags.waiting(entry.task.id, entry.repeatDate)
            OpeningRow(tag, open == rows.openTask, { rows.onOpen(open) }) {
                TaskPicture(entry.task.pictogram, entry.task.type, rows.catalogue)
                BesideOrBelow(
                    end = {
                        entry.waitingSince?.let {
                            Text(waitingSinceWords(it), style = MaterialTheme.typography.bodyMedium)
                        }
                    },
                    Modifier.weight(1f),
                ) { TaskWords(entry.title, entry.task, rows.isWide) }
            }
        }
    }
}

@Composable
private fun ExpiredTasks(
    expired: List<HelperExpiredTask>,
    rows: Rows,
) {
    if (expired.isEmpty()) return
    Panel(stringResource(Res.string.helper_tasks_expired_about), below = null) {
        WithDividers(expired, { it.task.id to it.repeatDate }) { entry ->
            val open = OpenTask(entry.task.id, entry.repeatDate)
            val tag = HelperTags.expired(entry.task.id, entry.repeatDate)
            OpeningRow(tag, open == rows.openTask, { rows.onOpen(open) }) {
                TaskPicture(entry.task.pictogram, entry.task.type, rows.catalogue)
                BesideOrBelow(
                    end = { Text(dateWords(entry.date), style = MaterialTheme.typography.bodyMedium) },
                    Modifier.weight(1f),
                ) { TaskWords(entry.title, entry.task, rows.isWide) { QuietText(entry.reason.words()) } }
            }
        }
    }
}

/** A task that waits for approval, with the day and time wished. There is nothing to do with it, so it is only read. */
@Composable
private fun ProposalRow(
    proposal: HelperProposalDto,
    rows: Rows,
) {
    val task = proposal.task
    TaskRow(Modifier.testTag(HelperTags.proposal(proposal.id)).semantics(mergeDescendants = true) {}) {
        TaskPicture(task.pictogram, task.type, rows.catalogue)
        val time = task.time.takeIf { task.timeMode == TimeMode.FIXED_TIME }
        BesideOrBelow(end = { DayAndPoints(task.date, time, task.energy, rows.today) }, Modifier.weight(1f)) {
            TaskWords(task.title, task, rows.isWide) { QuietText(stringResource(Res.string.helper_waits_approval)) }
        }
    }
}

/** A task or series with how often it comes, how it stands when that is not just planned, and its day. */
@Composable
private fun ListedRow(
    listed: HelperListedTask,
    rows: Rows,
) {
    val task = listed.task
    // By the task alone: its next time can change while it is open.
    val isOpen = rows.openTask?.taskId == task.id
    val open = OpenTask(task.id, listed.next?.repeatDate)
    OpeningRow(HelperTags.listed(task.id), isOpen, { rows.onOpen(open) }) {
        TaskPicture(task.pictogram, task.type, rows.catalogue)
        BesideOrBelow(
            end = { DayAndPoints(listed.day, listed.timeOfDay(), listed.energy, rows.today) },
            Modifier.weight(1f),
        ) {
            TaskWords(listed.title, task, rows.isWide) {
                listed.next
                    ?.status
                    ?.takeIf { it != HelperTaskStatus.PLANNED }
                    ?.let { StatusText(it) }
                if (listed.waits) QuietText(stringResource(Res.string.helper_waits))
            }
        }
    }
}

/** For the end of a row: the day, and below it the time, if it has one, and the points. */
@Composable
private fun DayAndPoints(
    day: LocalDate?,
    time: LocalTime?,
    energy: Int,
    today: LocalDate,
) {
    day?.let {
        val words = if (it == today) stringResource(Res.string.next_due_today) else dateWords(it)
        Text(words, style = MaterialTheme.typography.bodyMedium)
    }
    val points = stringResource(Res.string.helper_points, energy)
    QuietText(listOfNotNull(time?.format(hourMinute), points).joinToString(" · "))
}
