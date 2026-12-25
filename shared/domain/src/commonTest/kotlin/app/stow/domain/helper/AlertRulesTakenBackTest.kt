package app.stow.domain.helper

import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-42 (AC-39a "the helper's alerts then follow the task as any
 * other task that is not done"; spec 005 AC-35, AC-36): Late alerts of an
 * occurrence whose tick was taken back (`Occurrence.takenBackAt`).
 *
 * Reading, the simplest one: such an occurrence is late when its wait has
 * ended and its tick is off, whichever comes last. So one that is already late
 * gives a new alert in the look that follows, also when an earlier alert for
 * the same day and time has closed or was Handled, but never beside one that is
 * still open. Only the wait before re-planning starts again, not this one.
 *
 * Medicine is at 08:00 with a wait of two hours.
 */
class AlertRulesTakenBackTest {
    private val medicine = medicine()
    private val late = lateFacts(medicine)

    /** Monday's dose, whose tick was taken back at [hour]:[minute] on [on]. */
    private fun dose(
        hour: Int,
        minute: Int = 0,
        on: LocalDate = MONDAY,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): AlertOccurrence {
        val dose = medicine.occurrence(MONDAY, status = status)
        return dose.copy(occurrence = dose.occurrence.copy(takenBackAt = LocalDateTime(on, LocalTime(hour, minute))))
    }

    @Test
    fun `AC-39a AC-35 a late task gives a new alert when its tick is taken back after the first closed as done`() {
        val closed = listOf(late.stored(open = false))

        val result = look(medicine, dose(11), lookedAt = MONDAY.at(10, 35), now = MONDAY.at(11), alerts = closed)

        assertEquals(listOf(late), result.opened)
        assertEquals(emptyList(), result.closed)
    }

    @Test
    fun `AC-39a AC-35 a task ticked in time and taken back after its wait is late at once`() {
        val result = look(medicine, dose(14), lookedAt = MONDAY.at(8, 10), now = MONDAY.at(14))

        assertEquals(listOf(late), result.opened)
    }

    @Test
    fun `AC-39a AC-35 a task ticked and taken back before its wait has passed is late when it has`() {
        val before = look(medicine, dose(9), now = MONDAY.at(9))
        val after = look(medicine, dose(9), lookedAt = MONDAY.at(9), now = MONDAY.at(10))

        assertEquals(emptyList(), before.opened)
        assertEquals(MONDAY.at(10), before.nextLook)
        assertEquals(listOf(late), after.opened)
    }

    @Test
    fun `AC-39a AC-35 the new alert comes once and never beside one that is still open`() {
        val open = listOf(late.stored())
        val atOnce = look(medicine, dose(11), lookedAt = MONDAY.at(10, 35), now = MONDAY.at(11), alerts = open)
        val handled = listOf(late.stored(open = false))
        val later = look(medicine, dose(11), lookedAt = MONDAY.at(11), now = MONDAY.at(12), alerts = handled)

        assertEquals(emptyList(), atOnce.opened)
        assertEquals(emptyList(), atOnce.closed)
        assertEquals(emptyList(), later.opened)
    }

    @Test
    fun `AC-39a AC-35 a dose of an earlier day that is Missed again is late as well`() {
        val missed = dose(9, on = TUESDAY, status = OccurrenceStatus.MISSED)
        val closed = listOf(late.stored(open = false))

        val result = look(medicine, missed, lookedAt = TUESDAY.at(8), now = TUESDAY.at(9), alerts = closed)

        assertEquals(listOf(late), result.opened)
    }

    @Test
    fun `AC-39a AC-35 a private task and one on the waiting list give no Late alert when taken back`() {
        val hidden = look(medicine(private = true), dose(11), lookedAt = MONDAY.at(10), now = MONDAY.at(11))
        val waiting = dose(11, status = OccurrenceStatus.WAITING)

        assertEquals(emptyList(), hidden.opened)
        assertEquals(emptyList(), look(medicine, waiting, lookedAt = MONDAY.at(10), now = MONDAY.at(11)).opened)
    }
}
