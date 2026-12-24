package app.stow.ui.helpers

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.stow.api.helper.InvitationResponse
import app.stow.ui.resources.Res
import app.stow.ui.resources.helpers_cancel_invitation
import app.stow.ui.resources.helpers_code
import app.stow.ui.resources.helpers_copy
import app.stow.ui.resources.helpers_link
import app.stow.ui.resources.helpers_new_invitation
import app.stow.ui.resources.helpers_open_about
import app.stow.ui.resources.helpers_open_hidden
import app.stow.ui.resources.helpers_open_title
import app.stow.ui.resources.helpers_open_until
import app.stow.ui.resources.helpers_share
import app.stow.ui.settings.Heading
import app.stow.ui.text.dayMonth
import app.stow.ui.today.hourMinute
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** The code is read aloud or typed from the screen, so it is set out in two halves. */
private const val HALF_CODE = 3

/**
 * The open invitation (slice 005 AC-6): open [until] then, with the link and code while the app still has what it
 * [made]. They are only shown, never kept (AC-45). The link can be sent when [canSend], and always without the code.
 */
@Composable
internal fun ColumnScope.OpenInvitation(
    until: Instant,
    made: InvitationResponse?,
    zone: TimeZone,
    canSend: Boolean,
    sharer: TextSharer?,
    onNew: () -> Unit,
    onCancel: () -> Unit,
) {
    val end = until.toLocalDateTime(zone)
    Heading(Res.string.helpers_open_title)
    BodyText(
        stringResource(Res.string.helpers_open_until, end.date.format(dayMonth), end.time.format(hourMinute)),
        Modifier.testTag(HelpersTags.UNTIL),
    )
    if (made == null) {
        BodyText(stringResource(Res.string.helpers_open_hidden))
    } else {
        BodyText(stringResource(Res.string.helpers_open_about))
        LinkPart(made.link, canSend, sharer)
        Heading(Res.string.helpers_code)
        Text(
            made.code.chunked(HALF_CODE).joinToString(" "),
            Modifier.padding(bottom = 16.dp).testTag(HelpersTags.CODE),
            style = MaterialTheme.typography.displaySmall,
        )
    }
    OtherButton(Res.string.helpers_new_invitation, HelpersTags.NEW_INVITATION, onClick = onNew)
    QuietButton(Res.string.helpers_cancel_invitation, HelpersTags.CANCEL, onCancel)
}

@Composable
private fun LinkPart(
    link: String,
    canSend: Boolean,
    sharer: TextSharer?,
) {
    // The new clipboard has no way to make a text entry in common code.
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    Heading(Res.string.helpers_link)
    Text(link, Modifier.testTag(HelpersTags.LINK), style = MaterialTheme.typography.bodyMedium)
    if (sharer != null) {
        MainButton(Res.string.helpers_share, HelpersTags.SHARE, canSend) { sharer.share(link) }
    }
    OtherButton(Res.string.helpers_copy, HelpersTags.COPY, canSend) { clipboard.setText(AnnotatedString(link)) }
}
