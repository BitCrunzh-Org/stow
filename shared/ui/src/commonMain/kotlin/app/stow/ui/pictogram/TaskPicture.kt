package app.stow.ui.pictogram

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import app.stow.client.views.TodayRow
import app.stow.domain.TaskType
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_type_appointment
import app.stow.ui.resources.ic_type_birthday
import app.stow.ui.resources.ic_type_daily_care
import app.stow.ui.resources.ic_type_household
import app.stow.ui.resources.ic_type_other
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * The picture a task shows while "Vis ikoner" is on (spec 003 AC-35 "Icons", AC-52): its pictogram when the
 * bundled set knows it, else its type icon, the same as in the add sheet (AC-36). A name the set does not know
 * (written by an older or newer app) shows the type icon too.
 */
fun taskPicture(
    pictogram: String?,
    type: TaskType,
    catalogue: PictogramCatalogue,
): DrawableResource = pictogram?.let { catalogue.byId(it) }?.drawable ?: type.icon()

/** The type's icon, as in the add sheet's type choice (AC-36). */
internal fun TaskType.icon(): DrawableResource =
    when (this) {
        TaskType.DAILY_CARE -> Res.drawable.ic_type_daily_care
        TaskType.APPOINTMENT -> Res.drawable.ic_type_appointment
        TaskType.HOUSEHOLD -> Res.drawable.ic_type_household
        TaskType.BIRTHDAY -> Res.drawable.ic_type_birthday
        TaskType.OTHER -> Res.drawable.ic_type_other
    }

/** The bundled set, loaded once by the caller while [wanted]; null while it loads or is not wanted. */
@Composable
fun rememberPictograms(wanted: Boolean): PictogramCatalogue? {
    val catalogue by produceState<PictogramCatalogue?>(null, wanted) {
        value = if (wanted) loadPictograms() else null
    }
    return catalogue
}

/**
 * The picture of [row], [size] large and tagged [tag]. Decorative: it has no screen reader label, so the title
 * next to it is read once (AC-35 "Icons"). While [catalogue] still loads, a task with a pictogram keeps an
 * empty space of the same size, so the row does not jump; a task without one shows its type icon at once.
 */
@Composable
fun TaskPicture(
    row: TodayRow,
    size: Dp,
    tag: String,
    catalogue: PictogramCatalogue?,
) {
    val drawable =
        when {
            row.pictogram == null -> row.type.icon()
            catalogue == null -> null
            else -> taskPicture(row.pictogram, row.type, catalogue)
        }
    if (drawable == null) {
        Spacer(Modifier.size(size))
    } else {
        Image(painterResource(drawable), contentDescription = null, Modifier.size(size).testTag(tag))
    }
}
