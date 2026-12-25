package app.stow.ui.next

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_anchor
import app.stow.ui.resources.ic_moved
import app.stow.ui.resources.moved_mark
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.priority_mark_high
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The anchor icon on an Anchored task, read as "Forankret" (Views "Detail settings": Anchor icon). */
@Composable
internal fun AnchorIcon(modifier: Modifier = Modifier) {
    Icon(
        painterResource(Res.drawable.ic_anchor),
        contentDescription = stringResource(Res.string.next_anchored),
        modifier = modifier,
    )
}

/**
 * The priority mark on a High priority task (Views "Detail settings": Priority mark), read as "Høj prioritet":
 * a small dot in the theme's main colour, not red (AC-42).
 */
@Composable
internal fun PriorityMark(tag: String) {
    val label = stringResource(Res.string.priority_mark_high)
    Box(
        Modifier
            .size(10.dp)
            .testTag(tag)
            .semantics { contentDescription = label }
            .background(MaterialTheme.colorScheme.primary, CircleShape),
    )
}

/**
 * The moved mark on a task the planner moved (AC-34), read as "Flyttet af Stow"; [modifier] carries the tag
 * and, where the view opens the mark, the tap. Where it does not, [size] may be less than what a finger needs.
 */
@Composable
internal fun MovedMarkBadge(
    modifier: Modifier,
    size: Dp = 48.dp,
) {
    val label = stringResource(Res.string.moved_mark)
    Box(
        modifier.size(size).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(Res.drawable.ic_moved), contentDescription = null, Modifier.size(18.dp))
    }
}
