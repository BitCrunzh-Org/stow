package app.stow.ui.helper

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.stow.domain.helper.Permission
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_ask_about
import app.stow.ui.resources.helper_ask_always
import app.stow.ui.resources.helper_ask_back
import app.stow.ui.resources.helper_ask_send
import app.stow.ui.resources.helper_ask_title
import app.stow.ui.resources.helper_may_bullet
import app.stow.ui.settings.SwitchRow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The heading of a page that takes the place of another: the keyboard goes on from here (slice 005 AC-44). */
@Composable
internal fun FocusedHeading(text: String) {
    val focus = remember { FocusFromCode() }
    PageHeading(
        text,
        Modifier
            .focusRequester(focus.requester)
            .onFocusChanged { if (!it.isFocused) focus.isAllowed = false }
            .focusProperties { canFocus = focus.isAllowed }
            .focusable(),
    )
    LaunchedEffect(focus) { focus.request() }
}

/** Focus for what is not a control: only [request] gives it, and Tab goes past. */
private class FocusFromCode {
    val requester = FocusRequester()
    var isAllowed = false

    fun request() {
        isAllowed = true
        requester.requestFocus()
    }
}

/** The [permissions] in plain words, always in the same order. */
@Composable
internal fun PermissionLines(permissions: Collection<Permission>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Permission.entries.filter { it in permissions }.forEach { permission ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(Res.string.helper_may_bullet),
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(stringResource(permission.words()), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/**
 * The page for choosing what to ask [userNickname] for, which starts with [start] (slice 005 AC-8, AC-11). See the
 * plan is always part of it. [canSend] says whether a choice is worth sending, and [problem] what went wrong.
 */
@Composable
internal fun ChoosePermissions(
    start: Set<Permission>,
    userNickname: String,
    problem: StringResource?,
    canSend: (Set<Permission>) -> Boolean,
    onSend: (Set<Permission>) -> Unit,
    onBack: () -> Unit,
) {
    var chosen by remember { mutableStateOf(start + Permission.SEE_PLAN) }
    FocusedHeading(stringResource(Res.string.helper_ask_title))
    Text(stringResource(Res.string.helper_ask_about, userNickname), style = MaterialTheme.typography.bodyLarge)
    Column {
        Permission.entries.forEach { permission ->
            val words = stringResource(permission.words())
            val isFixed = permission == Permission.SEE_PLAN
            SwitchRow(
                text = if (isFixed) stringResource(Res.string.helper_ask_always, words) else words,
                tag = HelperTags.permission(permission),
                on = permission in chosen,
                enabled = !isFixed,
            ) { on -> chosen = if (on) chosen + permission else chosen - permission }
        }
    }
    problem?.let { Problem(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = { onSend(chosen) },
            modifier = Modifier.testTag(HelperTags.ASK_SEND),
            enabled = canSend(chosen),
        ) {
            Text(stringResource(Res.string.helper_ask_send))
        }
        TextButton(onClick = onBack, modifier = Modifier.testTag(HelperTags.ASK_BACK)) {
            Text(stringResource(Res.string.helper_ask_back))
        }
    }
}
