package app.stow.ui.pictogram

import app.stow.domain.TaskType
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_type_appointment
import app.stow.ui.resources.ic_type_birthday
import app.stow.ui.resources.ic_type_daily_care
import app.stow.ui.resources.ic_type_household
import app.stow.ui.resources.ic_type_other
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * T-27c: which picture a task shows while "Vis ikoner" is on (spec 003 AC-35 "Icons", AC-52, AC-36): its
 * pictogram when the app knows it, else its type icon, the same five icons as the add sheet.
 *
 * API assumed (name chosen here), package `app.stow.ui.pictogram`:
 * - `fun taskPicture(pictogram: String?, type: TaskType, catalogue: PictogramCatalogue): DrawableResource`
 *   (public or internal), used by the Next, Today and Week screens.
 *
 * Reading chosen: a pictogram name the bundled set does not know (an older or newer app wrote it) shows the
 * type icon, as a task with no pictogram does.
 */
class TaskPictureTest {
    private val catalogue: PictogramCatalogue by lazy { runBlocking { loadPictograms() } }

    @Test
    fun `AC-35 a task with a known pictogram shows that pictogram`() {
        val medicine = assertNotNull(catalogue.byId("medicine"))

        assertEquals(medicine.drawable, taskPicture("medicine", TaskType.DAILY_CARE, catalogue))
    }

    @Test
    fun `AC-35 the pictogram wins over the type icon`() {
        val dentist = assertNotNull(catalogue.byId("dentist_1a"))

        assertEquals(dentist.drawable, taskPicture("dentist_1a", TaskType.HOUSEHOLD, catalogue))
    }

    @Test
    fun `AC-35 a task without a pictogram shows its type icon as in the add sheet`() {
        val expected =
            mapOf(
                TaskType.DAILY_CARE to Res.drawable.ic_type_daily_care,
                TaskType.APPOINTMENT to Res.drawable.ic_type_appointment,
                TaskType.HOUSEHOLD to Res.drawable.ic_type_household,
                TaskType.BIRTHDAY to Res.drawable.ic_type_birthday,
                TaskType.OTHER to Res.drawable.ic_type_other,
            )

        TaskType.entries.forEach { type ->
            assertEquals(expected.getValue(type), taskPicture(null, type, catalogue), "$type")
        }
    }

    @Test
    fun `AC-35 a task with a pictogram the app does not know shows its type icon`() {
        assertEquals(Res.drawable.ic_type_appointment, taskPicture("not_in_the_set", TaskType.APPOINTMENT, catalogue))
    }
}
