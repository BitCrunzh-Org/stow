package app.stow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.stow.client.helpers.Helpers
import app.stow.client.sync.SyncEngine
import app.stow.client.views.FormScope
import app.stow.client.views.formHelper
import app.stow.ui.task.TaskFormActions
import app.stow.ui.task.TaskFormFields
import app.stow.ui.task.TaskFormFlow
import app.stow.ui.task.TaskFormLook
import app.stow.ui.task.TaskFormScreen
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** The add and edit sheet's state holder over the engine (AC-36, AC-37); each new task gets a random UUID. */
@Composable
internal fun rememberTaskFormFlow(engine: SyncEngine): TaskFormFlow {
    val clock = koinInject<Clock>()
    return remember(engine, clock) { TaskFormFlow(engine.plan, phoneNow(clock), engine::enqueue, ::newTaskId) }
}

@OptIn(ExperimentalUuidApi::class)
internal fun newTaskId(): String = Uuid.random().toString()

/** The add and edit sheet over the main screen while [flow] has one open; it follows the helper (spec 005 AC-42). */
@Composable
internal fun TaskFormRoot(flow: TaskFormFlow) {
    val scope = rememberCoroutineScope()
    val state by flow.state.collectAsState()
    val helpers by koinInject<Helpers>().state.collectAsState()
    val actions = remember(flow) { TaskFormActionsOf(flow) { scope.launch { it() } } }
    TaskFormScreen(state, actions, TaskFormLook(helper = helpers.formHelper))
}

/** [TaskFormActions] onto [flow]; suspending work goes to [launch]. */
private class TaskFormActionsOf(
    private val flow: TaskFormFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : TaskFormActions,
    TaskFormFields by flow {
    override fun chooseScope(scope: FormScope) = flow.chooseScope(scope)

    override fun save() = launch { flow.save() }

    override fun answerUnanchor(yes: Boolean) = launch { flow.answerUnanchor(yes) }

    override fun close() = flow.close()
}
