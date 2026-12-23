package app.stow.helperweb

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.FormScope
import app.stow.client.views.TodayRow
import app.stow.helperweb.resources.Res
import app.stow.helperweb.resources.spike_add_task
import app.stow.helperweb.resources.spike_heading
import app.stow.ui.task.TaskFormActions
import app.stow.ui.task.TaskFormFields
import app.stow.ui.task.TaskFormFlow
import app.stow.ui.task.TaskFormScreen
import app.stow.ui.today.PushScreenState
import app.stow.ui.today.TodayActions
import app.stow.ui.today.TodayFlow
import app.stow.ui.today.TodayScreen
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

private val PAGE_WIDTH = 720.dp

/**
 * The browser spike (spec 005 AC-1): the phone's Today view and its task form over [SampleData], kept in
 * memory only. T-6 and later replace it with the helper's own views.
 */
@Composable
internal fun SpikeScreen() {
    val scope = rememberCoroutineScope()
    val plan = remember { SamplePlan() }
    val today = remember { TodayFlow(plan.shown, { SampleData.now }, plan::enqueue, plan::cancel, NoSnoozes) }
    val form = remember { TaskFormFlow(plan.shown, { SampleData.now }, plan::enqueue, plan::newTaskId) }
    val launch: (suspend () -> Unit) -> Unit = { work -> scope.launch { work() } }
    val shown by plan.shown.collectAsState()
    val todayState by today.state.collectAsState()
    val formState by form.state.collectAsState()
    LaunchedEffect(shown) { today.refresh() }

    Surface(Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = PAGE_WIDTH)) {
                Text(
                    stringResource(Res.string.spike_heading),
                    Modifier.padding(16.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                OutlinedButton(form::openAdd, Modifier.padding(horizontal = 16.dp)) {
                    Text(stringResource(Res.string.spike_add_task))
                }
                TodayScreen(todayState, PushScreenState(), remember { TodayActionsOf(today, form, launch) })
            }
            TaskFormScreen(formState, remember { FormActionsOf(form, launch) })
        }
    }
}

/** [TodayActions] onto the flows; the push stays closed in the spike. */
@Suppress("TooManyFunctions") // one per user action on the view
private class TodayActionsOf(
    private val today: TodayFlow,
    private val form: TaskFormFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : TodayActions {
    override fun tick(row: TodayRow) = launch { today.tick(row) }

    override fun openTask(row: TodayRow) = form.openEdit(row.occurrenceId)

    override fun postpone(row: TodayRow) = today.openPostpone(row)

    override fun skipEarlier(row: TodayRow) = launch { today.skipEarlier(row) }

    override fun undo() = launch { today.undo() }

    override fun undoGone() = today.undoGone()

    override fun toggleDone() = today.toggleDone()

    override fun toggleEarlier() = today.toggleEarlier()

    override fun showCalendar(shown: Boolean) = today.showCalendar(shown)

    override fun addAt(
        day: LocalDate,
        time: LocalTime,
    ) = form.openAddAt(day, time)

    override fun closePostpone() = today.closePostpone()

    override fun later(minutes: Int) = launch { today.later(minutes) }

    override fun pickTime(time: LocalTime) = launch { today.pickTime(time) }

    override fun anotherDay() = launch { today.anotherDay() }

    override fun skip() = launch { today.skip() }

    override fun openPush() = Unit

    override fun cancelPush() = Unit

    override fun confirmPush() = Unit

    override fun undoPush() = Unit

    override fun pushMessageShown() = Unit
}

/** [TaskFormActions] onto [flow]. */
private class FormActionsOf(
    private val flow: TaskFormFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : TaskFormActions,
    TaskFormFields by flow {
    override fun chooseScope(scope: FormScope) = flow.chooseScope(scope)

    override fun save() = launch { flow.save() }

    override fun answerUnanchor(yes: Boolean) = launch { flow.answerUnanchor(yes) }

    override fun close() = flow.close()
}
