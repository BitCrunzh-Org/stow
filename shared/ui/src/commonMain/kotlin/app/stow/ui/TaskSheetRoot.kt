package app.stow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.stow.client.store.LocalStore
import app.stow.client.sync.SyncEngine
import app.stow.client.views.HistoryRow
import app.stow.ui.next.PostponeActions
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.task.HistoryActions
import app.stow.ui.task.HistoryFlow
import app.stow.ui.task.HistoryScreen
import app.stow.ui.task.TaskChangeActions
import app.stow.ui.task.TaskFormFlow
import app.stow.ui.task.TaskSheetActions
import app.stow.ui.task.TaskSheetFlow
import app.stow.ui.task.TaskSheetView
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.koin.compose.koinInject
import kotlin.time.Clock

/**
 * The task sheet's state holder over the engine and this phone's snoozes (AC-37, AC-39). The main screen
 * keeps one; its Edit opens [taskForm]'s edit sheet and its History opens [history].
 */
@Composable
internal fun rememberTaskSheetFlow(
    engine: SyncEngine,
    store: LocalStore,
    taskForm: TaskFormFlow,
    history: HistoryFlow,
): TaskSheetFlow {
    val clock = koinInject<Clock>()
    return remember(engine, store, clock, taskForm, history) {
        TaskSheetFlow(
            engine.plan,
            phoneNow(clock),
            engine::enqueue,
            engine::cancel,
            StoredSnoozes(store) { TimeZone.currentSystemDefault() },
            taskForm::openEdit,
            history::open,
        )
    }
}

/**
 * The task sheet, its Postpone sheet and its Undo bar while [flow] has one to show; the open sheet's ticks follow
 * [engine]'s plan (spec 006 AC-9).
 */
@Composable
internal fun TaskSheetRoot(
    flow: TaskSheetFlow,
    engine: SyncEngine,
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(flow, engine) { engine.plan.collect { flow.refresh() } }
    val state by flow.state.collectAsState()
    val actions = remember(flow) { TaskSheetActionsOf(flow) { scope.launch { it() } } }
    TaskSheetView(state, actions)
}

/** A task's move history (AC-38) over the main screen while [flow] has one open. */
@Composable
internal fun HistoryRoot(flow: HistoryFlow) {
    val scope = rememberCoroutineScope()
    val state by flow.state.collectAsState()
    val actions =
        remember(flow) {
            object : HistoryActions {
                override fun undo(row: HistoryRow) {
                    scope.launch { flow.undo(row) }
                }

                override fun close() = flow.close()
            }
        }
    if (state.taskId != null) HistoryScreen(state, actions)
}

/** [TaskSheetActions] onto [flow]; suspending work goes to [launch]. */
private class TaskSheetActionsOf(
    private val flow: TaskSheetFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : TaskSheetActions,
    PostponeActions by SheetPostponeActionsOf(flow, launch),
    TaskChangeActions by TaskChangeActionsOf(flow, launch) {
    override fun done() = launch { flow.done() }

    override fun postpone() = flow.openPostpone()

    override fun edit() = flow.edit()

    override fun history() = launch { flow.history() }

    override fun close() = flow.close()

    override fun undo() = launch { flow.undo() }

    override fun undoGone() = flow.undoGone()

    override fun tickSubtask(subtaskId: String) = launch { flow.tickSubtask(subtaskId) }

    override fun answerDone(done: Boolean) = launch { flow.answerDone(done) }
}

/** The task sheet's Postpone sheet onto [flow]. */
private class SheetPostponeActionsOf(
    private val flow: TaskSheetFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : PostponeActions {
    override fun closePostpone() = flow.closePostpone()

    override fun later(minutes: Int) = launch { flow.later(minutes) }

    override fun pickTime(time: LocalTime) = launch { flow.pickTime(time) }

    override fun anotherDay() = launch { flow.anotherDay() }

    override fun skip() = launch { flow.skip() }
}

/** The task sheet's changes to the task onto [flow]. */
private class TaskChangeActionsOf(
    private val flow: TaskSheetFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : TaskChangeActions {
    override fun anchor() = launch { flow.anchor() }

    override fun unanchor() = launch { flow.unanchor() }

    override fun makePrivate() = launch { flow.makePrivate() }

    override fun makeShared() = launch { flow.makeShared() }

    override fun delete() = launch { flow.delete() }
}
