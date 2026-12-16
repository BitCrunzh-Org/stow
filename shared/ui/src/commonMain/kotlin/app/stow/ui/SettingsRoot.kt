package app.stow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.stow.api.AppViewDto
import app.stow.client.sync.SyncEngine
import app.stow.ui.settings.SettingsScreen
import app.stow.ui.settings.ViewDetail
import app.stow.ui.settings.ViewSettingsActions
import app.stow.ui.settings.ViewSettingsFlow
import kotlinx.coroutines.launch

/**
 * The settings over the main screen (AC-21, AC-35, AC-49): the view settings change through the engine's queue,
 * so the views and the bottom bar show each change at once; [onClose] closes them.
 */
@Composable
internal fun SettingsRoot(
    engine: SyncEngine,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val flow = remember(engine) { ViewSettingsFlow(engine.plan, engine::enqueue) }
    LaunchedEffect(flow) { engine.plan.collect { flow.refresh() } }
    val state by flow.state.collectAsState()
    val actions = remember(flow) { ViewSettingsActionsOf(flow) { scope.launch { it() } } }
    SettingsScreen(state, actions, onClose)
}

/** [ViewSettingsActions] onto [flow]; suspending work goes to [launch]. */
private class ViewSettingsActionsOf(
    private val flow: ViewSettingsFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : ViewSettingsActions {
    override fun startView(view: AppViewDto) = launch { flow.setStartView(view) }

    override fun shown(
        view: AppViewDto,
        shown: Boolean,
    ) = launch { flow.setShown(view, shown) }

    override fun calendar(on: Boolean) = launch { flow.setCalendarOn(on) }

    override fun detailsOf(view: AppViewDto) = flow.showDetailsOf(view)

    override fun detail(
        view: AppViewDto,
        detail: ViewDetail,
        on: Boolean,
    ) = launch { flow.setDetail(view, detail, on) }
}
