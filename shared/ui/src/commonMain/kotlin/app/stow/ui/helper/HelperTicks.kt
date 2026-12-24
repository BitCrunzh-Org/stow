package app.stow.ui.helper

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.stow.api.Action
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperTaskAction
import app.stow.client.helper.HelperTaskActions
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_subtasks_read_only
import app.stow.ui.resources.task_form_subtasks
import app.stow.ui.task.SubtaskActions
import app.stow.ui.task.SubtaskList
import app.stow.ui.task.SubtaskTick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** One press on a subtask of the task called [title]. */
private class HelperTick(
    val mark: Action.MarkSubtask,
    val title: String,
) {
    /** When the plan on the page is from as this is done; the next one has it, or what the user did since. */
    var doneAt by mutableStateOf<Instant?>(null)

    fun isNewerThan(shown: HelperPlanState.Shown) = doneAt == null || doneAt == shown.fetchedAt
}

/**
 * The helper ticks subtasks (slice 005 AC-47). As with [SavedAtOnce], they are sent one after the other and show at
 * once. One that is not done goes back to what the plan has, with the [problem].
 */
@Stable
internal class HelperTicks(
    private val page: PageNow,
    private val scope: CoroutineScope,
    private val problems: PageProblems,
) {
    private var ticks by mutableStateOf<List<HelperTick>>(emptyList())
    private val sending = Mutex()

    /** Goes up when another task is open, or none, so that a tick from before is not told of there. */
    private var opening = 0

    /** Why a tick in the open task was not done, until the next one. */
    var problem by mutableStateOf<StringResource?>(null)
        private set

    /** The ids of the subtasks of [task] that are ticked in [shown] and by what the helper has pressed. */
    fun doneIn(
        task: HelperOpenedTask,
        shown: HelperPlanState.Shown,
    ): Set<String> =
        ticks
            .filter { it.isNewerThan(shown) }
            .map { it.mark }
            .filter { it.taskId == task.task.id && it.repeatDate == task.repeatDate }
            .fold(task.subtasksDone) { done, mark -> if (mark.done) done + mark.subtaskId else done - mark.subtaskId }

    fun tick(
        task: HelperOpenedTask,
        subtaskId: String,
    ) {
        val shown = page.shown() ?: return
        val repeatDate = task.repeatDate ?: return
        val isDone = subtaskId in doneIn(task, shown)
        val tick = HelperTick(Action.MarkSubtask("", task.task.id, repeatDate, subtaskId, !isDone), task.title)
        ticks = ticks.filter { it.isNewerThan(shown) } + tick
        problem = null
        val mine = opening
        scope.launch { sending.withLock { if (tick in ticks) send(tick, mine) } }
    }

    private suspend fun send(
        tick: HelperTick,
        mine: Int,
    ) {
        val actions = listOf(tick.mark)
        val result = page.send(actions)
        val now = page.shown()?.fetchedAt
        when {
            // Forgotten meanwhile: the page has no plan, and says why.
            tick !in ticks -> {
                return
            }

            result == HelperSendResult.Done && now != null -> {
                tick.doneAt = now
            }

            else -> {
                ticks -= tick
                val words = result.words(actions)
                if (mine == opening) problem = words else problems.add(PageProblem(tick.title, words))
            }
        }
    }

    /** Another task is open, or none: what is ticked is still sent. */
    fun leaveTask() {
        opening++
        problem = null
    }

    /** There is no plan any more: what is not sent yet is dropped. */
    fun forget() {
        leaveTask()
        ticks = emptyList()
    }
}

/** The subtasks of the opened task, if any, with a tick for each when the helper may tick them now. */
@Composable
internal fun SubtasksOfTask(
    details: HelperOpenedTask,
    shown: HelperPlanState.Shown,
    ticks: HelperTicks,
) {
    val subtasks = details.task.subtasks
    if (subtasks.isEmpty()) return
    val canTick = HelperTaskAction.TICK in HelperTaskActions.allowed(details, shown.connection)
    val done = ticks.doneIn(details, shown)
    Column {
        Text(
            stringResource(Res.string.task_form_subtasks),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        SubtaskList(
            subtasks.map { SubtaskTick(it.id, it.title, it.id in done) },
            if (canTick) TicksOf(details, ticks) else null,
            enabled = !LocalReadOnly.current,
        )
        if (!canTick) {
            QuietText(
                stringResource(Res.string.helper_subtasks_read_only),
                Modifier.testTag(HelperTags.SUBTASKS_READ_ONLY),
            )
        }
        SendProblem(ticks.problem)
    }
}

private class TicksOf(
    private val task: HelperOpenedTask,
    private val ticks: HelperTicks,
) : SubtaskActions {
    override fun tickSubtask(subtaskId: String) = ticks.tick(task, subtaskId)

    /** Never asked: only the user is, on the phone (slice 006 AC-11). */
    override fun answerDone(done: Boolean) = Unit
}
