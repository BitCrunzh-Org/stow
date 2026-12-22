package app.stow.client.views

import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.TodayFixtures.todayOf
import app.stow.domain.TaskType
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-27c: what the "Vis ikoner" switch draws comes from the row (spec 003 AC-35 "Icons", AC-52). With the switch
 * on a task shows its pictogram, or its type icon when it has none, so every row the three views draw carries
 * both, whatever the switch says (the screens decide whether to draw it).
 *
 * API added in `app.stow.client.views` (names chosen here):
 * - `TodayRow.type: TaskType = TaskType.OTHER` and `TodayRow.pictogram: String? = null`, the last two parameters
 *   (in that order), copied from the occurrence's task by `TodayModel` (so also into `Next.task`, `Next.then` and
 *   `WeekDay.rows`, which are `TodayRow`s).
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00.
 */
class RowPictureTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0), title = "Tandlæge").copy(pictogram = "dentist_1a")
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val medicine = openTask("medicine", title = "Medicin").copy(type = TaskType.DAILY_CARE)

    private fun rowsOf(today: Today): List<TodayRow> = today.withTime + today.anyTime

    private fun rowOf(
        rows: List<TodayRow>,
        id: String,
    ): TodayRow = assertNotNull(rows.find { it.occurrenceId == id }, "no row $id in ${rows.map { it.occurrenceId }}")

    @Test
    fun `AC-35 a Today row carries its task's pictogram`() {
        val rows = rowsOf(todayOf(shownToday(dentist, laundry)))

        assertEquals("dentist_1a", rowOf(rows, occurrenceId(dentist)).pictogram)
    }

    @Test
    fun `AC-35 a Today row of a task without a pictogram carries none`() {
        val rows = rowsOf(todayOf(shownToday(dentist, laundry)))

        assertNull(rowOf(rows, occurrenceId(laundry)).pictogram)
    }

    @Test
    fun `AC-35 a Today row carries its task's type for the type icon`() {
        val rows = rowsOf(todayOf(shownToday(dentist, laundry, medicine)))

        assertEquals(TaskType.APPOINTMENT, rowOf(rows, occurrenceId(dentist)).type)
        assertEquals(TaskType.HOUSEHOLD, rowOf(rows, occurrenceId(laundry)).type)
        assertEquals(TaskType.DAILY_CARE, rowOf(rows, occurrenceId(medicine)).type)
    }

    @Test
    fun `AC-35 the Next task carries its task's pictogram and type`() {
        val next = NextTask.of(shownToday(dentist), afternoon)

        val task = assertNotNull(next.task)
        assertEquals("dentist_1a", task.pictogram)
        assertEquals(TaskType.APPOINTMENT, task.type)
    }

    @Test
    fun `AC-35 a Week row carries its task's pictogram and type`() {
        val week = WeekModel.of(shownToday(dentist, laundry), afternoon)
        val rows = week.days.flatMap { it.rows }

        val dentistRow = rowOf(rows, occurrenceId(dentist))
        assertEquals("dentist_1a", dentistRow.pictogram)
        assertEquals(TaskType.APPOINTMENT, dentistRow.type)
        assertNull(rowOf(rows, occurrenceId(laundry)).pictogram)
    }
}
