package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.stow.client.helper.CodeProblem
import app.stow.client.helper.HelperInvitation
import app.stow.client.helper.InvitationRefusal
import app.stow.client.helper.InvitationState
import app.stow.domain.helper.Permission
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_answer_unsure
import app.stow.ui.resources.helper_code_intro
import app.stow.ui.resources.helper_code_label
import app.stow.ui.resources.helper_code_not_six
import app.stow.ui.resources.helper_code_send
import app.stow.ui.resources.helper_code_title
import app.stow.ui.resources.helper_code_try_later
import app.stow.ui.resources.helper_code_wrong
import app.stow.ui.resources.helper_invitation_close
import app.stow.ui.resources.helper_invitation_closed_title
import app.stow.ui.resources.helper_invitation_helper_has_user
import app.stow.ui.resources.helper_invitation_later
import app.stow.ui.resources.helper_invitation_not_valid
import app.stow.ui.resources.helper_invitation_own_helper
import app.stow.ui.resources.helper_invitation_user_has_helper
import app.stow.ui.resources.helper_may_about
import app.stow.ui.resources.helper_offer_accept
import app.stow.ui.resources.helper_offer_may
import app.stow.ui.resources.helper_offer_others
import app.stow.ui.resources.helper_offer_title
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The pages of an opened invitation (slice 005 AC-7 to AC-9): its code, the offer, choosing others, and why it
 * cannot be used. The user is not named before the code is right. Requests run in [scope], which outlives the pages.
 */
@Composable
internal fun InvitationPages(
    state: InvitationState,
    invitation: HelperInvitation,
    scope: CoroutineScope,
) {
    when (state) {
        InvitationState.None -> {
            return
        }

        is InvitationState.EnterCode -> {
            InvitationPage {
                CodePage(state.problem, { scope.launch { invitation.enterCode(it) } }, invitation::close)
            }
        }

        is InvitationState.Offer -> {
            OfferPages(
                state,
                onAccept = { scope.launch { invitation.accept() } },
                onAsk = { scope.launch { invitation.ask(it) } },
                onClose = invitation::close,
            )
        }

        is InvitationState.Closed -> {
            InvitationPage { ClosedPage(state.reason, invitation::close) }
        }
    }
}

/** As wide as the sign-in screens. */
@Composable
private fun InvitationPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = PAGE_WIDTH)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
private fun CodePage(
    problem: CodeProblem?,
    onSend: (String) -> Unit,
    onClose: () -> Unit,
) {
    // Plain remember: the code must not land in saved state (AC-5).
    var code by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    PageHeading(stringResource(Res.string.helper_code_title))
    Text(stringResource(Res.string.helper_code_intro), style = MaterialTheme.typography.bodyLarge)
    OutlinedTextField(
        value = code,
        onValueChange = { code = it },
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(HelperTags.INVITE_CODE),
        label = { Text(stringResource(Res.string.helper_code_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onSend(code) }),
    )
    problem?.let { Problem(it.words()) }
    Button(onClick = { onSend(code) }, modifier = Modifier.fillMaxWidth().testTag(HelperTags.INVITE_SEND)) {
        Text(stringResource(Res.string.helper_code_send))
    }
    CloseButton(Res.string.helper_invitation_later, onClose)
    LaunchedEffect(focus) { focus.requestFocus() }
}

/** The offer, or the page for choosing what to ask for instead. */
@Composable
private fun OfferPages(
    offer: InvitationState.Offer,
    onAccept: () -> Unit,
    onAsk: (Set<Permission>) -> Unit,
    onClose: () -> Unit,
) {
    var isChoosing by remember { mutableStateOf(false) }
    val problem = if (offer.unanswered) Res.string.helper_answer_unsure else null
    if (isChoosing) {
        InvitationPage {
            // Sending the offer as it is accepts it.
            ChoosePermissions(offer.permissions, offer.nickname, problem, { true }, onAsk) { isChoosing = false }
        }
    } else {
        InvitationPage { OfferPage(offer, problem, onAccept, { isChoosing = true }, onClose) }
    }
}

@Composable
private fun OfferPage(
    offer: InvitationState.Offer,
    problem: StringResource?,
    onAccept: () -> Unit,
    onOthers: () -> Unit,
    onClose: () -> Unit,
) {
    FocusedHeading(stringResource(Res.string.helper_offer_title, offer.nickname))
    val about = stringResource(Res.string.helper_may_about, offer.nickname)
    Panel(stringResource(Res.string.helper_offer_may), about) { PermissionLines(offer.permissions) }
    problem?.let { Problem(it) }
    Button(onClick = onAccept, modifier = Modifier.fillMaxWidth().testTag(HelperTags.INVITE_ACCEPT)) {
        Text(stringResource(Res.string.helper_offer_accept))
    }
    OutlinedButton(onClick = onOthers, modifier = Modifier.fillMaxWidth().testTag(HelperTags.INVITE_OTHERS)) {
        Text(stringResource(Res.string.helper_offer_others))
    }
    CloseButton(Res.string.helper_invitation_later, onClose)
}

@Composable
private fun ClosedPage(
    reason: InvitationRefusal,
    onClose: () -> Unit,
) {
    FocusedHeading(stringResource(Res.string.helper_invitation_closed_title))
    StateLine(stringResource(reason.words()))
    CloseButton(Res.string.helper_invitation_close, onClose)
}

@Composable
private fun CloseButton(
    words: StringResource,
    onClose: () -> Unit,
) {
    TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth().testTag(HelperTags.INVITE_CLOSE)) {
        Text(stringResource(words))
    }
}

private fun CodeProblem.words(): StringResource =
    when (this) {
        CodeProblem.NOT_SIX_DIGITS -> Res.string.helper_code_not_six
        CodeProblem.WRONG_CODE -> Res.string.helper_code_wrong
        CodeProblem.TRY_LATER -> Res.string.helper_code_try_later
    }

private fun InvitationRefusal.words(): StringResource =
    when (this) {
        InvitationRefusal.NOT_VALID -> Res.string.helper_invitation_not_valid
        InvitationRefusal.OWN_HELPER -> Res.string.helper_invitation_own_helper
        InvitationRefusal.USER_HAS_HELPER -> Res.string.helper_invitation_user_has_helper
        InvitationRefusal.HELPER_HAS_USER -> Res.string.helper_invitation_helper_has_user
    }
