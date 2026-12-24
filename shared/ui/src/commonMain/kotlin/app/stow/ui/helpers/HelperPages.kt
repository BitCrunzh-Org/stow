package app.stow.ui.helpers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.PermissionRequestDto
import app.stow.client.helpers.HelpersState
import app.stow.client.helpers.asked
import app.stow.domain.helper.Permission
import app.stow.domain.helper.with
import app.stow.ui.helper.PermissionLines
import app.stow.ui.helper.isReadOut
import app.stow.ui.resources.Res
import app.stow.ui.resources.helpers_adjust
import app.stow.ui.resources.helpers_adjust_about
import app.stow.ui.resources.helpers_adjust_send
import app.stow.ui.resources.helpers_approve
import app.stow.ui.resources.helpers_ask_first
import app.stow.ui.resources.helpers_ask_first_about
import app.stow.ui.resources.helpers_asked_less
import app.stow.ui.resources.helpers_asked_more
import app.stow.ui.resources.helpers_asks
import app.stow.ui.resources.helpers_back
import app.stow.ui.resources.helpers_can
import app.stow.ui.resources.helpers_can_about
import app.stow.ui.resources.helpers_connected
import app.stow.ui.resources.helpers_decline_later
import app.stow.ui.resources.helpers_decline_waiting
import app.stow.ui.resources.helpers_paused
import app.stow.ui.resources.helpers_resume
import app.stow.ui.resources.helpers_setup
import app.stow.ui.resources.helpers_setup_done
import app.stow.ui.resources.helpers_waiting
import app.stow.ui.resources.helpers_waiting_about
import app.stow.ui.settings.SwitchRow
import app.stow.ui.text.dayMonth
import app.stow.ui.today.hourMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The [helper], connected or waiting for an answer (slice 005 AC-8, AC-11, AC-13 to AC-16), or the page for adjusting
 * what they ask for. That page closes when their request is no longer the same: the user answers only what they have
 * seen.
 *
 * What holds for now is at the top with the button that ends it. The rest that is seldom wanted is at the bottom.
 */
@Composable
internal fun HelperPages(
    helper: ConnectedHelperDto,
    state: HelpersState,
    zone: TimeZone,
    today: () -> LocalDate,
    actions: HelpersActions,
    lists: HelperListRows,
) {
    val scroll = rememberScrollState()
    val request = helper.request
    var isAdjusting by remember(request) { mutableStateOf(false) }
    if (request != null && isAdjusting) {
        AdjustingPage(request, helper.nickname, { actions.approve(request, it) }) { isAdjusting = false }
        return
    }
    ScrollingPage(scroll) {
        EndedNotes(state.now?.ended.orEmpty(), actions::confirmEnded)
        val title = if (helper.waiting) Res.string.helpers_waiting else Res.string.helpers_connected
        Text(
            stringResource(title, helper.nickname),
            Modifier.testTag(HelpersTags.HELPER).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        if (helper.waiting) {
            BodyText(stringResource(Res.string.helpers_waiting_about, helper.nickname))
        } else {
            LastActive(helper, today())
        }
        StatePart(helper, zone, actions)
        if (request != null) RequestPart(helper, request, actions) { isAdjusting = true }
        ProposalsPart(state.proposals, state.proposalProblem, actions::answer)
        SeenRow(lists, helper.nickname)
        ListRows(lists)
        // Someone who waits has no access to change yet.
        if (!helper.waiting) {
            NamedHeading(Res.string.helpers_can, helper.nickname)
            BodyText(stringResource(Res.string.helpers_can_about))
            UserSwitches(helper.permissions.toSet(), actions::change)
            SwitchRow(stringResource(Res.string.helpers_ask_first), HelpersTags.ASK_FIRST, helper.askFirst) {
                actions.askFirst(it)
            }
            BodyText(stringResource(Res.string.helpers_ask_first_about, helper.nickname))
            // What has begun is said at the top.
            if (helper.setupUntil == null) {
                SetupPart(helper.nickname) { actions.setupRights(on = true) { scroll.animateScrollTo(0) } }
            }
            if (helper.pausedUntil == null) {
                PausePart(helper.nickname, today) { day -> actions.pause(day) { scroll.animateScrollTo(0) } }
            }
        }
        RemovePart(helper, actions::remove)
    }
}

/** A pause and setup rights, and ending them early (AC-14, AC-15); nothing when there are none. */
@Composable
private fun StatePart(
    helper: ConnectedHelperDto,
    zone: TimeZone,
    actions: HelpersActions,
) {
    val pause = helper.pausedUntil?.let { stringResource(Res.string.helpers_paused, it.format(dayMonth)) }
    val setup =
        helper.setupUntil?.toLocalDateTime(zone)?.let {
            val time = it.time.format(hourMinute)
            stringResource(Res.string.helpers_setup, helper.nickname, it.date.format(dayMonth), time)
        }
    val lines = listOfNotNull(pause, setup)
    if (lines.isEmpty()) return
    Column(Modifier.testTag(HelpersTags.STATE).isReadOut(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lines.forEach { BodyText(it) }
    }
    if (pause != null) OtherButton(Res.string.helpers_resume, HelpersTags.RESUME, onClick = actions::resume)
    if (setup != null) {
        OtherButton(Res.string.helpers_setup_done, HelpersTags.SETUP_DONE) { actions.setupRights(on = false) }
    }
}

/** What the open [request] would change, and the three answers to it. */
@Composable
private fun RequestPart(
    helper: ConnectedHelperDto,
    request: PermissionRequestDto,
    actions: HelpersActions,
    onAdjust: () -> Unit,
) {
    NamedHeading(Res.string.helpers_asks, helper.nickname)
    helper.asked?.let {
        AskedLines(Res.string.helpers_asked_more, it.added, HelpersTags.ASKED_MORE)
        AskedLines(Res.string.helpers_asked_less, it.removed, HelpersTags.ASKED_LESS)
    }
    MainButton(Res.string.helpers_approve, HelpersTags.APPROVE) { actions.approve(request) }
    OtherButton(Res.string.helpers_adjust, HelpersTags.ADJUST, onClick = onAdjust)
    // Declining does not send a waiting helper away: they are then connected with what was offered.
    val decline = if (helper.waiting) Res.string.helpers_decline_waiting else Res.string.helpers_decline_later
    OtherButton(decline, HelpersTags.DECLINE) { actions.decline(request) }
}

@Composable
private fun AskedLines(
    title: StringResource,
    permissions: List<Permission>,
    tag: String,
) {
    if (permissions.isEmpty()) return
    Column(Modifier.padding(bottom = 8.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        PermissionLines(permissions, Permission::userWords)
    }
}

/** The switches, starting with what is asked for. */
@Composable
private fun AdjustingPage(
    request: PermissionRequestDto,
    nickname: String,
    onSend: (Set<Permission>) -> Unit,
    onBack: () -> Unit,
) {
    var chosen by remember(request) { mutableStateOf(request.permissions.toSet() + Permission.SEE_PLAN) }
    ScrollingPage {
        BodyText(stringResource(Res.string.helpers_adjust_about, nickname))
        NamedHeading(Res.string.helpers_can, nickname)
        UserSwitches(chosen) { permission, on -> chosen = chosen.with(permission, on) }
        MainButton(Res.string.helpers_adjust_send, HelpersTags.ADJUST_SEND) { onSend(chosen) }
        QuietButton(Res.string.helpers_back, HelpersTags.BACK, onBack)
    }
}

@Composable
internal fun NamedHeading(
    words: StringResource,
    nickname: String,
) {
    Text(
        stringResource(words, nickname),
        Modifier.padding(top = 16.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}
