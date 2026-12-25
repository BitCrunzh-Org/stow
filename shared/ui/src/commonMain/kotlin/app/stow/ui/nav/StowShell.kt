package app.stow.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.ui.OpenRequest
import app.stow.ui.OpenRequests
import app.stow.ui.resources.Res
import app.stow.ui.resources.add_task
import app.stow.ui.resources.ic_add
import app.stow.ui.resources.ic_next
import app.stow.ui.resources.ic_settings
import app.stow.ui.resources.ic_today
import app.stow.ui.resources.ic_week
import app.stow.ui.resources.open_settings
import app.stow.ui.text.label
import kotlinx.coroutines.flow.filterNotNull
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The main screen around the views (AC-21): the sync line and the settings
 * button at the top, one notice at a time, the selected view, a plus button,
 * and the bottom bar while more than Next is visible. The shell keeps which
 * view is selected; it starts at [startView], and a view that gets hidden
 * falls back to it. A reminder tapped in [requests] selects Today and, for one
 * task, hands its occurrence id to [onOpenTask]; the morning note selects
 * Week, or the start view while Week is hidden (spec 004 AC-15). [onView] hears
 * every view asked for, by a press in the bottom bar or a tapped reminder, also
 * the one already shown, so that Today goes back to today (AC-40).
 */
@Composable
fun StowShell(
    state: ShellState,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    onDismissNotice: (Long) -> Unit,
    requests: OpenRequests = remember { OpenRequests() },
    onOpenTask: (occurrenceId: String) -> Unit = {},
    onView: (AppViewDto) -> Unit = {},
    content: @Composable (AppViewDto) -> Unit,
) {
    val views = visibleViews(state.settings)
    var selected by remember { mutableStateOf(startView(state.settings)) }
    val open by rememberUpdatedState(onOpenTask)
    val viewAsked by rememberUpdatedState(onView)
    val select = { view: AppViewDto ->
        selected = view
        viewAsked(view)
    }
    LaunchedEffect(requests) {
        // A tapped reminder (spec 004 AC-15) opens Today, with its task's sheet, or Week for the morning note;
        // taken, so it opens once only.
        requests.pending.filterNotNull().collect { request ->
            select(if (request == OpenRequest.Week) AppViewDto.WEEK else AppViewDto.TODAY)
            if (request is OpenRequest.TaskSheet) open(request.occurrenceId)
            requests.taken(request)
        }
    }
    val shown = if (selected in views) selected else startView(state.settings)
    Scaffold(
        topBar = { TopLine(state, onSettings) },
        bottomBar = {
            if (showsBottomBar(state.settings)) BottomBar(views, shown, select)
        },
        floatingActionButton = { AddButton(onAdd) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            state.notices.firstOrNull()?.let { NoticeBar(it, onDismiss = onDismissNotice) }
            Box(Modifier.weight(1f).fillMaxWidth()) { content(shown) }
        }
    }
}

@Composable
private fun TopLine(
    state: ShellState,
    onSettings: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { SyncLine(state.syncStatus, state.zone) }
        IconButton(onClick = onSettings, modifier = Modifier.testTag(ShellTags.SETTINGS_BUTTON)) {
            Icon(
                painterResource(Res.drawable.ic_settings),
                contentDescription = stringResource(Res.string.open_settings),
            )
        }
    }
}

@Composable
private fun AddButton(onAdd: () -> Unit) {
    FloatingActionButton(onClick = onAdd, modifier = Modifier.testTag(ShellTags.ADD_BUTTON)) {
        Icon(painterResource(Res.drawable.ic_add), contentDescription = stringResource(Res.string.add_task))
    }
}

@Composable
private fun BottomBar(
    views: List<AppViewDto>,
    selected: AppViewDto,
    onSelect: (AppViewDto) -> Unit,
) {
    NavigationBar(Modifier.testTag(ShellTags.BOTTOM_BAR)) {
        views.forEach { view ->
            NavigationBarItem(
                selected = view == selected,
                onClick = { onSelect(view) },
                // The label names the view, so the icon needs no label of its own.
                icon = { Icon(painterResource(view.icon()), contentDescription = null) },
                label = { Text(stringResource(view.label())) },
                modifier = Modifier.testTag(ShellTags.tab(view)),
            )
        }
    }
}

private fun AppViewDto.icon(): DrawableResource =
    when (this) {
        AppViewDto.NEXT -> Res.drawable.ic_next
        AppViewDto.TODAY -> Res.drawable.ic_today
        AppViewDto.WEEK -> Res.drawable.ic_week
    }
