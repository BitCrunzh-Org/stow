package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * T-3 occurrences and statuses (AC-5). Expected values come from spec 001 AC-5,
 * the *Tasks* "Task status and repetition" table ("Moved: becomes Planned in the
 * new slot") and the owner's answer to issue #4 (move count kept, with a moved
 * flag, while the status is Planned).
 *
 * Scenario: vacuuming every day at 10:00 from Thursday 10 December 2026.
 * Friday's vacuuming is not done and is moved to a later day.
 */
class OccurrenceTest {
    private val thursday = LocalDate(2026, 12, 10)
    private val friday = LocalDate(2026, 12, 11)
    private val saturday = LocalDate(2026, 12, 12)
    private val sunday = LocalDate(2026, 12, 13)
    private val monday = LocalDate(2026, 12, 14)

    private val vacuuming =
        Task.create(
            id = TaskId("vacuuming"),
            title = "Vacuuming",
            date = thursday,
            type = TaskType.HOUSEHOLD,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(10, 0),
            repeat = RepeatRule.Daily,
        )

    /** Thursday, Friday, Saturday and Sunday occurrences of the vacuuming series. */
    private fun series(): List<Occurrence> = occurrencesBetween(vacuuming, thursday, monday).filter { it.date < monday }

    private fun fridayOccurrence(): Occurrence = series().single { it.date == friday }

    // ---------------------------------------------------------------- statuses

    @Test
    fun `AC-5 an occurrence can have each status from the tasks spec and no other`() {
        assertEquals(
            setOf("PLANNED", "DONE", "SKIPPED", "MOVED", "CANCELLED", "WAITING", "MISSED"),
            OccurrenceStatus.entries.map { it.name }.toSet(),
        )
    }

    @Test
    fun `AC-5 a new occurrence is Planned and never moved and not hand-placed and not waiting and not marked not-moved`() {
        val occurrence = fridayOccurrence()

        assertEquals(OccurrenceStatus.PLANNED, occurrence.status)
        assertEquals(0, occurrence.moveCount)
        assertFalse(occurrence.moved)
        assertFalse(occurrence.handPlaced)
        assertEquals(null, occurrence.waitingSince)
        assertFalse(occurrence.notMoved)
    }

    // ---------------------------------------------------------------- one occurrence, not the series

    @Test
    fun `AC-5 marking one occurrence Done leaves the other occurrences of the series Planned`() {
        val before = series()

        val after = before.map { if (it.date == friday) it.copy(status = OccurrenceStatus.DONE) else it }

        assertEquals(OccurrenceStatus.DONE, after.single { it.date == friday }.status)
        assertEquals(before.filter { it.date != friday }, after.filter { it.date != friday })
        assertTrue(after.filter { it.date != friday }.all { it.status == OccurrenceStatus.PLANNED })
    }

    @Test
    fun `AC-5 changing one occurrence does not change the series it was expanded from`() {
        val before = series()

        val skipped = fridayOccurrence().copy(status = OccurrenceStatus.SKIPPED)
        val moved = fridayOccurrence().movedTo(saturday, LocalTime(14, 0))

        assertEquals(OccurrenceStatus.SKIPPED, skipped.status)
        assertTrue(moved.moved)
        assertEquals(before, series())
    }

    @Test
    fun `AC-5 moving one occurrence leaves the other occurrences of the series where they were`() {
        val before = series()

        val after = before.map { if (it.date == friday) it.movedTo(sunday, LocalTime(14, 0)) else it }

        // Thursday, Saturday and Sunday are exactly as before; only Friday's became a moved one.
        assertEquals(before.filter { it.date != friday }, after.filter { !it.moved })
        assertEquals(1, after.count { it.moved })
    }

    @Test
    fun `AC-5 every occurrence of a series is its own value with its own date`() {
        val occurrences = series()

        assertEquals(listOf(thursday, friday, saturday, sunday), occurrences.map { it.date })
        assertEquals(occurrences.size, occurrences.toSet().size)
        assertNotEquals(occurrences[0], occurrences[1])
    }

    // ---------------------------------------------------------------- moving

    @Test
    fun `AC-5 a moved occurrence is Planned in its new slot`() {
        val moved = fridayOccurrence().movedTo(saturday, LocalTime(14, 0))

        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        assertEquals(saturday, moved.date)
        assertEquals(LocalTime(14, 0), moved.time)
        assertEquals(vacuuming.id, moved.taskId)
    }

    @Test
    fun `AC-5 a moved occurrence has a move count of 1 and the moved flag`() {
        val moved = fridayOccurrence().movedTo(saturday, LocalTime(14, 0))

        assertEquals(1, moved.moveCount)
        assertTrue(moved.moved)
    }

    @Test
    fun `AC-5 the move count keeps adding up over several moves and reaches 3 on the third move`() {
        // Friday -> Saturday -> Sunday -> Monday: the "ask after 3 moves" point.
        val once = fridayOccurrence().movedTo(saturday, LocalTime(10, 0))
        val twice = once.movedTo(sunday, LocalTime(10, 0))
        val threeTimes = twice.movedTo(monday, LocalTime(10, 0))

        assertEquals(listOf(1, 2, 3), listOf(once, twice, threeTimes).map { it.moveCount })
        assertTrue(threeTimes.moved)
        assertEquals(OccurrenceStatus.PLANNED, threeTimes.status)
        assertEquals(monday, threeTimes.date)
    }

    @Test
    fun `AC-5 an open-for-the-day occurrence can be moved to a day without a time`() {
        val laundry =
            Task.create(id = TaskId("laundry"), title = "Laundry", date = friday, type = TaskType.HOUSEHOLD)
        val fridayLaundry = occurrencesBetween(laundry, friday, saturday).single { it.date == friday }

        val moved = fridayLaundry.movedTo(sunday, null)

        assertEquals(sunday, moved.date)
        assertEquals(null, moved.time)
        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        assertEquals(1, moved.moveCount)
        assertTrue(moved.moved)
    }

    @Test
    fun `AC-5 a waiting occurrence that is placed again is Planned and counts the move`() {
        val waiting = fridayOccurrence().copy(status = OccurrenceStatus.WAITING)

        val placed = waiting.movedTo(sunday, LocalTime(10, 0))

        assertEquals(OccurrenceStatus.PLANNED, placed.status)
        assertEquals(1, placed.moveCount)
        assertTrue(placed.moved)
    }

    @Test
    fun `AC-5 moving an occurrence does not change the original value`() {
        val original = fridayOccurrence()

        original.movedTo(saturday, LocalTime(14, 0))

        assertEquals(friday, original.date)
        assertEquals(0, original.moveCount)
        assertFalse(original.moved)
    }
}
