package app.stow.ui.signin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.sign_in_check_mail
import app.stow.ui.resources.sign_in_check_mail_title
import app.stow.ui.resources.sign_in_check_mail_web
import app.stow.ui.resources.sign_in_email_intro
import app.stow.ui.resources.sign_in_email_label
import app.stow.ui.resources.sign_in_have_link
import app.stow.ui.resources.sign_in_link_expired
import app.stow.ui.resources.sign_in_link_expired_title
import app.stow.ui.resources.sign_in_new_link
import app.stow.ui.resources.sign_in_nickname_intro
import app.stow.ui.resources.sign_in_nickname_label
import app.stow.ui.resources.sign_in_nickname_send
import app.stow.ui.resources.sign_in_nickname_title
import app.stow.ui.resources.sign_in_other_address
import app.stow.ui.resources.sign_in_paste_label
import app.stow.ui.resources.sign_in_paste_send
import app.stow.ui.resources.sign_in_send_link
import app.stow.ui.resources.sign_in_title
import app.stow.ui.text.plainWords
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The sign-in screens (AC-5, AC-6): email, check mail with the paste field,
 * nickname, and link expired. Stateless apart from what is typed in its
 * fields; [SignInFlow] decides the step. No address is shown back, so the
 * screens look the same whether or not the address has an account.
 */
@Composable
fun SignInScreen(
    state: SignInState,
    onSendLink: (String) -> Unit,
    onHaveLink: () -> Unit,
    onPaste: (String) -> Unit,
    onNickname: (String) -> Unit,
    onNewLink: () -> Unit,
    place: SignInPlace = SignInPlace.PHONE,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (state.step) {
            SignInStep.EMAIL -> EmailStep(state.problem, onSendLink, onHaveLink)
            SignInStep.CHECK_MAIL -> CheckMailStep(state.problem, place, onPaste, onNewLink)
            SignInStep.NICKNAME -> NicknameStep(state.problem, onNickname)
            SignInStep.LINK_EXPIRED -> LinkExpiredStep(state.problem, onNewLink)
        }
    }
}

@Composable
private fun ColumnScope.EmailStep(
    problem: SignInProblem?,
    onSendLink: (String) -> Unit,
    onHaveLink: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf("") }
    Title(Res.string.sign_in_title)
    Body(Res.string.sign_in_email_intro)
    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        modifier = Modifier.fillMaxWidth().testTag(SignInTags.EMAIL_FIELD),
        label = { Text(stringResource(Res.string.sign_in_email_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onSendLink(email) }),
    )
    Problem(problem)
    Button(onClick = { onSendLink(email) }, modifier = Modifier.fillMaxWidth().testTag(SignInTags.SEND_LINK)) {
        Text(stringResource(Res.string.sign_in_send_link))
    }
    TextButton(onClick = onHaveLink, modifier = Modifier.fillMaxWidth().testTag(SignInTags.HAVE_LINK)) {
        Text(stringResource(Res.string.sign_in_have_link))
    }
}

@Composable
private fun ColumnScope.CheckMailStep(
    problem: SignInProblem?,
    place: SignInPlace,
    onPaste: (String) -> Unit,
    onNewLink: () -> Unit,
) {
    // Plain remember: the pasted text holds a sign-in token, which must not land in saved state (AC-6).
    var pasted by remember { mutableStateOf("") }
    Title(Res.string.sign_in_check_mail_title)
    Body(place.checkMailWords(), Modifier.testTag(SignInTags.CHECK_MAIL_TEXT))
    OutlinedTextField(
        value = pasted,
        onValueChange = { pasted = it },
        modifier = Modifier.fillMaxWidth().testTag(SignInTags.PASTE_FIELD),
        label = { Text(stringResource(Res.string.sign_in_paste_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onPaste(pasted) }),
    )
    Problem(problem)
    Button(onClick = { onPaste(pasted) }, modifier = Modifier.fillMaxWidth().testTag(SignInTags.PASTE_SEND)) {
        Text(stringResource(Res.string.sign_in_paste_send))
    }
    TextButton(onClick = onNewLink, modifier = Modifier.fillMaxWidth().testTag(SignInTags.NEW_LINK)) {
        Text(stringResource(Res.string.sign_in_other_address))
    }
}

private fun SignInPlace.checkMailWords(): StringResource =
    when (this) {
        SignInPlace.PHONE -> Res.string.sign_in_check_mail
        SignInPlace.WEB -> Res.string.sign_in_check_mail_web
    }

@Composable
private fun ColumnScope.NicknameStep(
    problem: SignInProblem?,
    onNickname: (String) -> Unit,
) {
    var nickname by rememberSaveable { mutableStateOf("") }
    Title(Res.string.sign_in_nickname_title)
    Body(Res.string.sign_in_nickname_intro)
    OutlinedTextField(
        value = nickname,
        onValueChange = { nickname = it },
        modifier = Modifier.fillMaxWidth().testTag(SignInTags.NICKNAME_FIELD),
        label = { Text(stringResource(Res.string.sign_in_nickname_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onNickname(nickname) }),
    )
    Problem(problem)
    Button(onClick = { onNickname(nickname) }, modifier = Modifier.fillMaxWidth().testTag(SignInTags.NICKNAME_SEND)) {
        Text(stringResource(Res.string.sign_in_nickname_send))
    }
}

@Composable
private fun ColumnScope.LinkExpiredStep(
    problem: SignInProblem?,
    onNewLink: () -> Unit,
) {
    Title(Res.string.sign_in_link_expired_title)
    Body(Res.string.sign_in_link_expired, Modifier.testTag(SignInTags.LINK_EXPIRED_TEXT))
    Problem(problem)
    Button(onClick = onNewLink, modifier = Modifier.fillMaxWidth().testTag(SignInTags.NEW_LINK)) {
        Text(stringResource(Res.string.sign_in_new_link))
    }
}

@Composable
private fun Title(text: StringResource) {
    Text(stringResource(text), style = MaterialTheme.typography.headlineSmall)
}

@Composable
private fun Body(
    text: StringResource,
    modifier: Modifier = Modifier,
) {
    Text(stringResource(text), modifier, style = MaterialTheme.typography.bodyLarge)
}

/** The plain sentence for [problem], read out by screen readers when it appears. */
@Composable
private fun Problem(problem: SignInProblem?) {
    if (problem == null) return
    Text(
        stringResource(problem.plainWords()),
        Modifier.testTag(SignInTags.PROBLEM).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
    )
}
