// The parts that the task rows of Plan and of the Tasks area share (slice 005 AC-24, AC-27).
@file:Suppress("ktlint:standard:filename")

package app.stow.ui.helper

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stow.api.helper.HelperTaskDto
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.next.AnchorIcon
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.icon
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_priority_low
import app.stow.ui.resources.priority_mark_high
import app.stow.ui.text.plainWords
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** A row that opens its task. The focus comes back here when the task is closed (AC-44). */
@Composable
internal fun OpeningRow(
    tag: String,
    isOpen: Boolean,
    onOpen: () -> Unit,
    sidePadding: Dp = 0.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val focus = remember { FocusRequester() }
    var hasBeenOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isOpen) {
        if (hasBeenOpen && !isOpen) focus.requestFocus()
        hasBeenOpen = isOpen
    }
    TaskRow(
        Modifier
            .testTag(tag)
            .focusRequester(focus)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = sidePadding),
        content,
    )
}

/** How every row with a task is laid out. */
@Composable
internal fun TaskRow(
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(modifier)
            .heightIn(min = 48.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

/**
 * The [pictogram] of a task, or the icon of its [type] when it has none the set knows. Decorative, as the title is
 * beside it. An empty space while the set loads, so the row does not jump.
 */
@Composable
internal fun TaskPicture(
    pictogram: String?,
    type: TaskType,
    catalogue: PictogramCatalogue?,
) {
    val size = Modifier.size(24.dp)
    val known = pictogram?.let { catalogue?.byId(it) }
    when {
        known != null -> Image(painterResource(known.drawable), null, size)
        pictogram != null && catalogue == null -> Spacer(size)
        else -> Icon(painterResource(type.icon()), null, size, tint = MaterialTheme.colorScheme.primary)
    }
}

/** The [title] with the anchor, then how often the task comes, its type and its priority, and what [more] says. */
@Composable
internal fun TaskWords(
    title: String,
    task: HelperTaskDto,
    isWide: Boolean,
    more: @Composable () -> Unit = {},
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
            if (task.anchored) AnchorIcon(Modifier.size(18.dp))
        }
        val facts = listOfNotNull(repeatWords(task.repeat), stringResource(task.type.plainWords()), priorityMark(task))
        // On a phone they do not fit on one line.
        if (isWide) QuietText(facts.joinToString(" · ")) else facts.forEach { QuietText(it) }
        more()
    }
}

/** The priority of a task that is not normal, as on the phone's own rows. */
@Composable
private fun priorityMark(task: HelperTaskDto): String? =
    when (task.priority) {
        Priority.HIGH -> stringResource(Res.string.priority_mark_high)
        Priority.NORMAL -> null
        Priority.LOW -> stringResource(Res.string.helper_priority_low)
    }

/** A row for each of [items], which [id] tells apart, with a line between them. */
@Composable
internal fun <T> WithDividers(
    items: List<T>,
    id: (T) -> Any,
    row: @Composable (T) -> Unit,
) {
    items.forEachIndexed { index, item ->
        key(id(item)) {
            if (index > 0) HorizontalDivider()
            row(item)
        }
    }
}
