package app.stow.ui.helpers

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.client.helpers.HelpersProblem
import app.stow.client.helpers.HelpersState
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.domain.helper.with
import app.stow.ui.helper.PermissionSwitches
import app.stow.ui.helper.Problem
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_try_again
import app.stow.ui.resources.helpers_about
import app.stow.ui.resources.helpers_back
import app.stow.ui.resources.helpers_can_any
import app.stow.ui.resources.helpers_choose_about
import app.stow.ui.resources.helpers_choose_replaces
import app.stow.ui.resources.helpers_invite
import app.stow.ui.resources.helpers_make
import app.stow.ui.settings.ChoiceRow
import app.stow.ui.settings.Heading
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The user's helper, or inviting one (slice 005 AC-6, AC-8, AC-11, AC-13 to AC-16): shows [state] and reports to
 * [actions]. [lists] are the rows that open what helpers did and were told (AC-40). What went wrong stays above the
 * part that scrolls, so it is seen from every switch and button.
 */
@Composable
internal fun HelpersPage(
    state: HelpersState,
    zone: TimeZone,
    today: () -> LocalDate,
    actions: HelpersActions,
    lists: HelperListRows,
    sharer: TextSharer?,
) {
    Column(Modifier.fillMaxSize()) {
        state.problem?.let {
            Problem(it.words(), Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp), HelpersTags.PROBLEM)
        }
        val helper = state.now?.helper
        when {
            state.now == null -> NothingKnown(state.problem, actions::retry)
            helper != null -> HelperPages(helper, state, zone, today, actions, lists)
            else -> InvitingPages(state, zone, actions, lists, sharer)
        }
    }
}

/** A plain scrolling column, as the other settings pages. */
@Composable
internal fun ScrollingPage(
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun BodyText(
    text: String,
    modifier: Modifier = Modifier,
) = Text(text, modifier, style = MaterialTheme.typography.bodyLarge)

/** The one thing most likely wanted on the page. */
@Composable
internal fun MainButton(
    words: StringResource,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(onClick, Modifier.fillMaxWidth().testTag(tag), enabled) { Text(stringResource(words)) }
}

@Composable
internal fun OtherButton(
    words: StringResource,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().testTag(tag), enabled) { Text(stringResource(words)) }
}

@Composable
internal fun QuietButton(
    words: StringResource,
    tag: String,
    onClick: () -> Unit,
) {
    TextButton(onClick, Modifier.fillMaxWidth().testTag(tag)) { Text(stringResource(words)) }
}

/** Whether there is a helper is not known, so nothing is offered but to ask again. */
@Composable
private fun NothingKnown(
    problem: HelpersProblem?,
    onRetry: () -> Unit,
) = ScrollingPage {
    if (problem == null) {
        BodyText(stringResource(Res.string.helper_checking))
    } else {
        OtherButton(Res.string.helper_try_again, HelpersTags.RETRY, onClick = onRetry)
    }
}

/** Without a helper: what one is, the open invitation, or choosing what a new one offers (AC-6). */
@Composable
private fun InvitingPages(
    state: HelpersState,
    zone: TimeZone,
    actions: HelpersActions,
    lists: HelperListRows,
    sharer: TextSharer?,
) {
    var isChoosing by remember { mutableStateOf(false) }
    val open = state.now?.invitation
    when {
        isChoosing -> {
            ChoosingPage(
                replaces = open != null,
                onMake = { chosen -> actions.invite(chosen) { isChoosing = false } },
                onBack = { isChoosing = false },
            )
        }

        open != null -> {
            // Without contact another invitation may have taken this one's place.
            val hasContact = state.problem != HelpersProblem.NO_CONTACT
            ScrollingPage {
                EndedNotes(state.now?.ended.orEmpty(), actions::confirmEnded)
                OpenInvitation(
                    until = open.expiresAt,
                    made = state.made,
                    zone = zone,
                    canSend = hasContact,
                    sharer = sharer,
                    onNew = { isChoosing = true },
                    onCancel = actions::cancelInvitation,
                )
                ListRows(lists)
            }
        }

        else -> {
            ScrollingPage {
                EndedNotes(state.now?.ended.orEmpty(), actions::confirmEnded)
                BodyText(stringResource(Res.string.helpers_about))
                MainButton(Res.string.helpers_invite, HelpersTags.INVITE) { isChoosing = true }
                ListRows(lists)
            }
        }
    }
}

/** A preset, Support to begin with, and each permission on or off. Nothing is made before [onMake]. */
@Composable
private fun ChoosingPage(
    replaces: Boolean,
    onMake: (Set<Permission>) -> Unit,
    onBack: () -> Unit,
) {
    var chosen by remember { mutableStateOf(PermissionPreset.SUPPORT.permissions) }
    ScrollingPage {
        BodyText(stringResource(Res.string.helpers_choose_about))
        if (replaces) BodyText(stringResource(Res.string.helpers_choose_replaces))
        Column(Modifier.selectableGroup()) {
            val current = PermissionPreset.of(chosen)
            PermissionPreset.entries.forEach { preset ->
                ChoiceRow(stringResource(preset.words()), HelpersTags.preset(preset), preset == current, true) {
                    chosen = preset.permissions
                }
            }
        }
        Heading(Res.string.helpers_can_any)
        UserSwitches(chosen) { permission, on -> chosen = chosen.with(permission, on) }
        MainButton(Res.string.helpers_make, HelpersTags.MAKE) { onMake(chosen) }
        QuietButton(Res.string.helpers_back, HelpersTags.BACK, onBack)
    }
}

/** The switches in the user's words. */
@Composable
internal fun UserSwitches(
    on: Set<Permission>,
    onChange: (Permission, Boolean) -> Unit,
) = PermissionSwitches(on, Permission::userWords, HelpersTags::permission, onChange)
