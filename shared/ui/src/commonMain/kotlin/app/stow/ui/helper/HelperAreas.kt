package app.stow.ui.helper

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperArea
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_area_attention
import app.stow.ui.resources.helper_area_connection
import app.stow.ui.resources.helper_area_plan
import app.stow.ui.resources.helper_area_statistics
import app.stow.ui.resources.helper_area_tasks
import app.stow.ui.resources.helper_area_user_view
import app.stow.ui.resources.helper_helping
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val MENU_WIDTH = 248.dp

/** Keeps the page's panels from getting too wide to read across. */
private val CONTENT_WIDTH = 1080.dp

/**
 * The areas as a menu beside the page with [content], or as tabs above it. The page starts at its top again when
 * [pageKey] changes, and [bar] stays below it.
 */
@Composable
internal fun AreaLayout(
    isWide: Boolean,
    chosen: HelperArea,
    onChoose: (HelperArea) -> Unit,
    userNickname: String?,
    pageKey: Any?,
    bar: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (isWide) {
        Row {
            Column(Modifier.width(MENU_WIDTH).verticalScroll(rememberScrollState()).padding(16.dp)) {
                userNickname?.let { User(it) }
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HelperArea.entries.forEach { AreaChoice(it, it == chosen, Modifier.fillMaxWidth(), onChoose) }
                }
            }
            Column(Modifier.weight(1f)) {
                AreaPage(chosen to pageKey, Modifier.weight(1f, fill = false), Modifier.padding(24.dp), content)
                bar()
            }
        }
    } else {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            HelperArea.entries.forEach { AreaChoice(it, it == chosen, Modifier, onChoose) }
        }
        Column {
            val inside = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            AreaPage(chosen to pageKey, Modifier.weight(1f, fill = false), inside, content)
            bar()
        }
    }
}

/** The page of the chosen area; each [page] starts at its top. [inside] is what scrolls. */
@Composable
private fun AreaPage(
    page: Any,
    modifier: Modifier,
    inside: Modifier,
    content: @Composable () -> Unit,
) {
    key(page) {
        Column(modifier.verticalScroll(rememberScrollState()).then(inside)) {
            Column(
                Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) { content() }
        }
    }
}

/** Whom the helper helps. */
@Composable
private fun User(nickname: String) {
    Row(
        Modifier
            .padding(start = 8.dp, end = 8.dp, bottom = 16.dp)
            .testTag(HelperTags.USER)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier.size(40.dp).background(colors.primaryContainer, CircleShape).clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                nickname.take(1).uppercase(),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onPrimaryContainer,
            )
        }
        Column {
            Text(nickname, style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(Res.string.helper_helping, nickname),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AreaChoice(
    area: HelperArea,
    isChosen: Boolean,
    modifier: Modifier,
    onChoose: (HelperArea) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(if (isChosen) colors.secondaryContainer else Color.Transparent)
            .testTag(HelperTags.area(area))
            .selectable(selected = isChosen, role = Role.Tab, onClick = { onChoose(area) })
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            stringResource(area.label()),
            color = if (isChosen) colors.onSecondaryContainer else colors.onSurface,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

internal fun HelperArea.label(): StringResource =
    when (this) {
        HelperArea.ATTENTION -> Res.string.helper_area_attention
        HelperArea.PLAN -> Res.string.helper_area_plan
        HelperArea.TASKS -> Res.string.helper_area_tasks
        HelperArea.STATISTICS -> Res.string.helper_area_statistics
        HelperArea.CONNECTION -> Res.string.helper_area_connection
        HelperArea.USER_VIEW -> Res.string.helper_area_user_view
    }
