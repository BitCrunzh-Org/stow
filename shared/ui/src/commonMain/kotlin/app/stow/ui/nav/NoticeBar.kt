package app.stow.ui.nav

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.client.store.Notice
import app.stow.ui.resources.Res
import app.stow.ui.resources.dismiss_notice
import app.stow.ui.resources.ic_close
import app.stow.ui.text.noticeWords
import app.stow.ui.text.noticeWordsWithoutTask
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * One dismissible notice for a change the server did not take (AC-16), in
 * plain words for its reject reason and naming the task; a notice without
 * a task title is worded for its kind of change (OQ-14 #91 item 4).
 */
@Composable
fun NoticeBar(
    notice: Notice,
    modifier: Modifier = Modifier,
    onDismiss: (Long) -> Unit,
) {
    val title = notice.taskTitle
    val words =
        if (title != null) {
            stringResource(notice.reason.noticeWords(), title)
        } else {
            stringResource(notice.actionKind.noticeWordsWithoutTask())
        }
    Surface(
        modifier.fillMaxWidth().testTag(ShellTags.NOTICE),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(words, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { onDismiss(notice.id) }, modifier = Modifier.testTag(ShellTags.NOTICE_DISMISS)) {
                Icon(
                    painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.dismiss_notice),
                )
            }
        }
    }
}
