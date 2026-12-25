package app.stow.ui.helper

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.Dp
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
import app.stow.ui.resources.helper_view_layout
import app.stow.ui.resources.helper_view_phone
import app.stow.ui.resources.helper_view_tablet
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
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** As wide as a phone and a tablet are, with the edge of the frame (AC-25a). */
private val PHONE_WIDTH = 400.dp
private val TABLET_WIDTH = 800.dp

private val FRAME_SHAPE = RoundedCornerShape(16.dp)

/**
 * The area "Brugerens visning" (slice 005 AC-25, AC-25a): the phone's own Next, Today and Week with the user's details,
 * only to look at, in a frame as wide as a phone or a tablet.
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
    AsOn(choices.layout, onLayout = { onChoose(choices.copy(layout = it)) }) {
        CompositionLocalProvider(LocalShownToHelper provides true) {
            when (chosen) {
                AppViewDto.NEXT -> UsersNext(plan, now)
                AppViewDto.TODAY -> UsersToday(plan, now, day = null, choices, onChoose)
                AppViewDto.WEEK -> UsersWeek(plan, now, choices, onChoose)
            }
        }
    }
}

/**
 * The user's [screen] in a frame as wide as [layout] is, or as there is room for, below the choice of layout. Without
 * room for more than a phone there is nothing to choose.
 */
@Composable
private fun AsOn(
    layout: ViewLayout,
    onLayout: (ViewLayout) -> Unit,
    screen: @Composable () -> Unit,
) {
    BoxWithConstraints {
        val hasChoice = maxWidth > PHONE_WIDTH
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (hasChoice) LayoutChoice(layout, onLayout)
            // The edge is drawn over the space around what is on the screen, which so has all of the width.
            Box(
                Modifier
                    .widthIn(max = layout.width())
                    .fillMaxWidth()
                    .testTag(HelperTags.VIEW_FRAME)
                    .border(1.dp, MaterialTheme.colorScheme.outline, FRAME_SHAPE),
            ) { screen() }
        }
    }
}

private fun ViewLayout.width(): Dp =
    when (this) {
        ViewLayout.PHONE -> PHONE_WIDTH
        ViewLayout.TABLET -> TABLET_WIDTH
    }

private fun ViewLayout.label(): StringResource =
    when (this) {
        ViewLayout.PHONE -> Res.string.helper_view_phone
        ViewLayout.TABLET -> Res.string.helper_view_tablet
    }

@Composable
private fun LayoutChoice(
    chosen: ViewLayout,
    onChoose: (ViewLayout) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.helper_view_layout), style = MaterialTheme.typography.titleSmall)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ViewLayout.entries.forEach {
                ChoiceChip(it.label(), isChosen = it == chosen, HelperTags.layout(it)) { onChoose(it) }
            }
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
            ChoiceChip(view.label(), isChosen = view == chosen, HelperTags.view(view)) { onChoose(view) }
        }
    }
}

@Composable
private fun ChoiceChip(
    label: StringResource,
    isChosen: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = isChosen,
        onClick = onClick,
        // Heavier too, so that the choice does not show by colour alone (AC-44).
        label = { Text(stringResource(label), fontWeight = if (isChosen) FontWeight.SemiBold else null) },
        modifier = Modifier.testTag(tag).semantics { role = Role.Tab },
    )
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
