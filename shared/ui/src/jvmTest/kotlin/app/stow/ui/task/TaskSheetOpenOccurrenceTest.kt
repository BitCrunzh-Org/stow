package app.stow.ui.task

import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spec 004 T-13 (AC-15): "Tapping a reminder opens the app on that task's sheet." A reminder carries only the
 * occurrence id (design §8), so the task sheet opens from that id, looked up in the shown plan. When the
 * occurrence is no longer in the plan (deleted, or a newer pull dropped it), no sheet opens and nothing fails;
 * the app just shows Today.
 *
 * Today is Tuesday 15 December 2026, 15:00 in Copenhagen. The plan: laundry ("Vasketøj", open for the day),
 * medicine at 20:00 ("Medicin", Anchored), a diary ("Dagbog", open for the day, Private), and gym ("Træning"),
 * left Planned yesterday (Monday 14 December).
 *
 * API (name chosen here): `TaskSheetFlow.openOccurrence(occurrenceId: String): Boolean` opens the sheet for
 * that occurrence as a tap on its row would, and returns whether it was in the shown plan.
 */
class TaskSheetOpenOccurrenceTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val now: Now = at(15, 0)
    private val monday: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)
    private val snoozes = StoredSnoozes(SqlDelightStore(DriverFactory().createDriver()), zone)

    private val laundry = openTask("laundry", "Vasketøj")
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val diary = openTask("diary", "Dagbog").copy(private = true)
    private val gym = openTask("gym", "Træning")

    private fun flow(): TaskSheetFlow {
        val tasks = listOf(laundry, medicine, diary, gym)
        val occurrences =
            listOf(laundry, medicine, diary).map { occurrenceOf(it) } +
                occurrenceOf(gym).copy(repeatDate = monday, date = monday)
        val queue = FakeQueue(copyWith(tasks, occurrences)) { now }
        return TaskSheetFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes, {}, {})
    }

    private fun TaskSheetFlow.sheet(): TaskSheet = assertNotNull(state.value.sheet, "a task sheet should be open")

    @Test
    fun `AC-15 tapping a reminder opens the sheet of that time of the task`() {
        val flow = flow()

        assertTrue(flow.openOccurrence("occ-laundry"))

        val sheet = flow.sheet()
        assertEquals("occ-laundry", sheet.row.occurrenceId)
        assertEquals("task-laundry", sheet.row.taskId)
        assertEquals("Vasketøj", sheet.row.title)
        assertEquals(TODAY, sheet.row.date)
        assertFalse(sheet.anchored)
        assertFalse(sheet.private)
    }

    @Test
    fun `AC-15 the sheet opened from a reminder shows the task's time and that it is Anchored`() {
        val flow = flow()

        flow.openOccurrence("occ-medicine")

        val sheet = flow.sheet()
        assertEquals(LocalTime(20, 0), sheet.row.time)
        assertTrue(sheet.row.anchored)
        assertTrue(sheet.anchored)
    }

    @Test
    fun `AC-15 the sheet opened from a reminder of a Private task knows it is Private`() {
        val flow = flow()

        flow.openOccurrence("occ-diary")

        assertTrue(flow.sheet().private)
    }

    @Test
    fun `AC-15 a reminder of a time of the task on another day opens the sheet for that day`() {
        val flow = flow()

        assertTrue(flow.openOccurrence("occ-gym"))

        assertEquals(monday, flow.sheet().row.date)
        assertEquals("Træning", flow.sheet().row.title)
    }

    @Test
    fun `AC-15 a reminder whose time of the task is no longer in the plan opens no sheet`() {
        val flow = flow()

        assertFalse(flow.openOccurrence("occ-gone"))

        assertNull(flow.state.value.sheet)
    }
}
