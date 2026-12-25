package app.stow.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.TodayDetailsDto
import app.stow.client.views.MovedMark
import app.stow.client.views.SubtaskProgress
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.AnchorIcon
import app.stow.ui.next.MovedMarkBadge
import app.stow.ui.next.PriorityMark
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.TaskPicture
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_energy
import app.stow.ui.task.SubtaskProgressBar
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/**
 * What a Today row shows besides its title (AC-35): the view's detail switches, its moved marks and the
 * pictogram set for "Vis ikoner" (null while it loads or the switch is off); the subtask [progress] by
 * occurrence id (spec 006 AC-12); [ticked] the occurrences just ticked on their cards (AC-39a).
 */
internal data class RowLook(
    val details: TodayDetailsDto,
    val marks: Map<String, MovedMark>,
    val catalogue: PictogramCatalogue? = null,
    val progress: Map<String, SubtaskProgress> = emptyMap(),
    val ticked: Set<String> = emptySet(),
)

/** The size of a task's picture (AC-35 "Icons") and of the moved mark, which is not pressed here. */
private val PICTURE_SIZE = 24.dp

/**
 * A task's picture while "Vis ikoner" is on, its title with the priority mark on a High task and the anchor icon,
 * then its time, energy and note, each only while its detail is on (AC-35); the moved mark after the energy while the
 * planner moved it (AC-34). A task with subtasks has its progress bar under the title (spec 006 AC-12).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RowText(
    row: TodayRow,
    look: RowLook,
) {
    val details = look.details
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (details.icons) TaskPicture(row, PICTURE_SIZE, TodayTags.picture(row.occurrenceId), look.catalogue)
            Text(row.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
            val high = row.priority == Priority.HIGH
            if (details.priorityMark && high) PriorityMark(TodayTags.priority(row.occurrenceId))
            if (details.anchorIcon && row.anchored) AnchorIcon()
        }
        look.progress[row.occurrenceId]?.let { SubtaskProgressBar(row.occurrenceId, it) }
        // Flows onto a second line at large font sizes, so the energy is never squeezed into a broken word (AC-43).
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val time = row.time?.takeIf { details.time }
            time?.let { Text(it.format(hourMinute), style = MaterialTheme.typography.bodyMedium) }
            if (details.energy) {
                Text(stringResource(Res.string.next_energy, row.energy), style = MaterialTheme.typography.bodyMedium)
            }
            if (row.occurrenceId in look.marks) {
                MovedMarkBadge(Modifier.testTag(TodayTags.movedMark(row.occurrenceId)), PICTURE_SIZE)
            }
        }
        val note = row.note?.takeIf { details.taskNote }
        note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
