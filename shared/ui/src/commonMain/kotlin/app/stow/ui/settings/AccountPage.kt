package app.stow.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.AccountDto
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_account_invalid_nickname
import app.stow.ui.resources.settings_account_nickname
import app.stow.ui.resources.settings_account_offline
import app.stow.ui.resources.settings_account_save
import app.stow.ui.resources.settings_sign_out
import org.jetbrains.compose.resources.stringResource

/**
 * The account (AC-10) and Sign out (AC-9; AC-41): the email, the nickname in a field with a save button, and
 * Sign out, which is there also when the account could not be fetched, since signing out works offline.
 */
@Composable
internal fun AccountPage(
    state: AccountState,
    actions: AccountActions,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.problem?.let { AccountProblemLine(it) }
        state.account?.let { AccountFields(it, actions) }
        OutlinedButton(onClick = actions::signOut, modifier = Modifier.testTag(SettingsTags.SIGN_OUT)) {
            Text(stringResource(Res.string.settings_sign_out))
        }
    }
}

@Composable
private fun AccountFields(
    account: AccountDto,
    actions: AccountActions,
) {
    Text(account.email, Modifier.testTag(SettingsTags.ACCOUNT_EMAIL))
    var nickname by rememberSaveable(account.nickname) { mutableStateOf(account.nickname) }
    OutlinedTextField(
        value = nickname,
        onValueChange = { nickname = it },
        label = { Text(stringResource(Res.string.settings_account_nickname)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(SettingsTags.ACCOUNT_NICKNAME),
    )
    Button(onClick = { actions.changeNickname(nickname) }, modifier = Modifier.testTag(SettingsTags.ACCOUNT_SAVE)) {
        Text(stringResource(Res.string.settings_account_save))
    }
}

@Composable
private fun AccountProblemLine(problem: AccountProblem) {
    val words =
        when (problem) {
            AccountProblem.OFFLINE -> Res.string.settings_account_offline
            AccountProblem.INVALID_NICKNAME -> Res.string.settings_account_invalid_nickname
        }
    Text(
        stringResource(words),
        Modifier.testTag(SettingsTags.PROBLEM).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
    )
}
