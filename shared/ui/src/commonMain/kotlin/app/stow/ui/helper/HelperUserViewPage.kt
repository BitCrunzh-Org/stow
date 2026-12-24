package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperUserView
import app.stow.client.views.Moves
import app.stow.client.views.NextTask
import app.stow.client.views.ViewPrefs
import app.stow.domain.Now
import app.stow.ui.LocalShownToHelper
import app.stow.ui.next.NextScreen
import app.stow.ui.next.NextState
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_area_user_view
import app.stow.ui.resources.helper_tasks_about
import app.stow.ui.settings.NoNextActions
import app.stow.ui.settings.NoTodayActions
import app.stow.ui.settings.NoWeekActions
import app.stow.ui.task.SubtaskTicking
import app.stow.ui.text.label
import app.stow.ui.today.PushScreenState
import app.stow.ui.today.TodayActions
import app.stow.ui.today.TodayScreen
import app.stow.ui.today.TodayState
import app.stow.ui.week.OpenDayScreen
import app.stow.ui.week.WeekActions
import app.stow.ui.week.WeekScreen
import app.stow.ui.week.WeekState
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

/**
 * The area "Brugerens visning" (slice 005 AC-25): the phone's own Next, Today and Week with the user's details, only
 * to look at.
 */
@Composable
internal fun UserViewPage(
    plan: HelperPlan,
    now: Now,
    choices: UserViewChoices,
    onChoose: (UserViewChoices) -> Unit,
) {
    val views = ViewPrefs.visibleViews(plan.viewSettings)
    val chosen = choices.view?.takeIf { it in views } ?: ViewPrefs.startView(plan.viewSettings)
    Column {
        PageHeading(stringResource(Res.string.helper_area_user_view))
        Text(
            stringResource(Res.string.helper_tasks_about),
            Modifier.testTag(HelperTags.VIEW_ABOUT),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (ViewPrefs.showsBottomBar(plan.viewSettings)) {
        ViewChoice(views, chosen) { onChoose(choices.copy(view = it)) }
    }
    CompositionLocalProvider(LocalShownToHelper provides true) {
        when (chosen) {
            AppViewDto.NEXT -> UsersNext(plan, now)
            AppViewDto.TODAY -> UsersToday(plan, now, day = null, choices, onChoose)
            AppViewDto.WEEK -> UsersWeek(plan, now, choices, onChoose)
        }
    }
}

@Composable
private fun ViewChoice(
    views: List<AppViewDto>,
    chosen: AppViewDto,
    onChoose: (AppViewDto) -> Unit,
) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        views.forEach { view ->
            val isChosen = view == chosen
            FilterChip(
                selected = isChosen,
                onClick = { onChoose(view) },
                // Heavier too, so that the choice does not show by colour alone (AC-44).
                label = {
                    Text(stringResource(view.label()), fontWeight = if (isChosen) FontWeight.SemiBold else null)
                },
                modifier = Modifier.testTag(HelperTags.view(view)).semantics { role = Role.Tab },
            )
        }
    }
}

@Composable
private fun UsersNext(
    plan: HelperPlan,
    now: Now,
) {
    val state =
        remember(plan, now) {
            val shown = HelperUserView.shownPlan(plan)
            val next = NextTask.of(shown, now)
            NextState(
                next = next,
                marks = Moves.marks(shown, AppViewDto.NEXT),
                subtasks = next.task?.let { SubtaskTicking.ticksOf(shown, it) }.orEmpty(),
            )
        }
    NextScreen(state, NoNextActions)
}

/** Today, or the [day] opened in Week. */
@Composable
private fun UsersToday(
    plan: HelperPlan,
    now: Now,
    day: LocalDate?,
    choices: UserViewChoices,
    onChoose: (UserViewChoices) -> Unit,
) {
    val content =
        remember(plan, now, day) {
            val shown = HelperUserView.shownPlan(plan)
            TodayState(
                today = HelperUserView.today(plan, now, day ?: now.date).copy(showPush = false),
                marks = Moves.marks(shown, AppViewDto.TODAY),
                progress = SubtaskTicking.progressOf(shown),
            )
        }
    val state =
        content.copy(
            doneOpen = choices.isDoneOpen,
            earlierOpen = choices.isEarlierOpen,
            calendarShown = choices.isCalendar,
        )
    val actions =
        object : TodayActions by NoTodayActions {
            override fun toggleDone() = onChoose(choices.copy(isDoneOpen = !choices.isDoneOpen))

            override fun toggleEarlier() = onChoose(choices.copy(isEarlierOpen = !choices.isEarlierOpen))

            override fun showCalendar(shown: Boolean) = onChoose(choices.copy(isCalendar = shown))
        }
    if (day == null) {
        TodayScreen(state, PushScreenState(), actions)
    } else {
        OpenDayScreen(state, PushScreenState(), actions) { onChoose(choices.copy(openDay = null)) }
    }
}

@Composable
private fun UsersWeek(
    plan: HelperPlan,
    now: Now,
    choices: UserViewChoices,
    onChoose: (UserViewChoices) -> Unit,
) {
    if (choices.openDay != null) {
        UsersToday(plan, now, choices.openDay, choices, onChoose)
        return
    }
    val state =
        remember(plan, now) {
            val shown = HelperUserView.shownPlan(plan)
            WeekState(
                week = HelperUserView.week(plan, now),
                marks = Moves.marks(shown, AppViewDto.WEEK),
                progress = SubtaskTicking.progressOf(shown),
            )
        }
    val actions =
        object : WeekActions by NoWeekActions {
            override fun openDay(date: LocalDate) = onChoose(choices.copy(openDay = date))
        }
    WeekScreen(state, actions)
}
