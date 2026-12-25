package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-11 determinism (AC-22): the planner gives the same output for the same
 * input. Every public [Planner] function is run twice on equal inputs and the
 * results are compared whole (occurrences, moves and signals). The purity half
 * of AC-22 (no I/O, logging, clock, Random or `actual`) is checked by
 * `PurityTest` in jvmTest.
 *
 * The scenario mixes the rules so that ordering, making room, the waiting list,
 * Done by and keeps sliding all play a part. The days: Tuesday 15 December 2026
 * onward; each day holds 8 energy points and 4 tasks.
 *
 * - Tuesday: Vacuum (moved twice before), Laundry (energy 3), Call the bank
 *   (Done by Friday, High), a fixed-time Phone call at 10:00 and Brush teeth
 *   (Anchored) are left undone.
 * - Wednesday holds 3 Anchored tasks; Thursday and Friday are full.
 * - Sort old photos (Low) has waited since Monday evening.
 * - Pay rent (Low) sits on Saturday and may be moved aside.
 */
class DeterminismTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private fun busyWeek(now: Now): PlanScenario {
        val scenario = PlanScenario(now, DayLimit(energy = 8, tasks = 4), sameDaySettings)
        scenario.chore("Vacuum", tuesday, energy = 2, moveCount = 2)
        scenario.chore("Laundry", tuesday, energy = 3)
        scenario.chore("Call the bank", tuesday, priority = Priority.HIGH, doneBy = friday)
        scenario.fixedChore("Phone call", tuesday, LocalTime(10, 0))
        scenario.anchored("Brush teeth", tuesday)
        scenario.anchoredTasks("Wednesday", wednesday, count = 3)
        scenario.anchoredTasks("Thursday", thursday, count = 4)
        scenario.anchoredTasks("Friday", friday, count = 4)
        scenario.chore(
            "Sort old photos",
            monday,
            priority = Priority.LOW,
            status = OccurrenceStatus.WAITING,
            waitingSince = LocalDateTime(monday, LocalTime(22, 0)),
        )
        scenario.chore("Pay rent", saturday, priority = Priority.LOW)
        return scenario
    }

    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))
    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))

    @Test
    fun `AC-22 replan gives the same result for the same input`() {
        val input = busyWeek(endOfTuesday).input()

        val first = Planner.replan(input)
        val second = Planner.replan(input)

        assertTrue(first.moves.isNotEmpty(), "the scenario makes moves, so the comparison means something")
        assertEquals(first, second)
    }

    @Test
    fun `AC-22 replan gives the same result for two equal inputs built separately`() {
        val first = Planner.replan(busyWeek(endOfTuesday).input())
        val second = Planner.replan(busyWeek(endOfTuesday).input())

        assertEquals(first, second)
    }

    @Test
    fun `AC-22 replan is not affected by an earlier run on other input`() {
        val input = busyWeek(endOfTuesday).input()
        val other = busyWeek(tuesdayAfternoon).input()

        val first = Planner.replan(input)
        Planner.replan(other)
        Planner.pushRestOfDay(other, Actor.USER)
        val again = Planner.replan(input)

        assertEquals(first, again)
    }

    @Test
    fun `AC-22 replan leaves its input unchanged`() {
        val input = busyWeek(endOfTuesday).input()
        val copy = busyWeek(endOfTuesday).input()

        Planner.replan(input)

        assertEquals(copy, input)
    }

    @Test
    fun `AC-22 push preview and push give the same result for the same input`() {
        val input = busyWeek(tuesdayAfternoon).input()

        assertEquals(Planner.previewPushRestOfDay(input), Planner.previewPushRestOfDay(input))
        val first = Planner.pushRestOfDay(input, Actor.USER)
        assertTrue(first.moves.isNotEmpty(), "the push moves Tuesday's tasks")
        assertEquals(first, Planner.pushRestOfDay(input, Actor.USER))
    }

    @Test
    fun `AC-22 undo gives the same result for the same input`() {
        val before = busyWeek(tuesdayAfternoon).input()
        val pushed = Planner.pushRestOfDay(before, Actor.USER)
        val after = before.copy(occurrences = pushed.occurrences)

        assertEquals(Planner.undoMoves(after, pushed.moves), Planner.undoMoves(after, pushed.moves))
    }

    @Test
    fun `AC-22 day load gives the same result for the same input`() {
        val input = busyWeek(endOfTuesday).input()

        listOf(tuesday, wednesday, thursday, friday, saturday).forEach { day ->
            assertEquals(Planner.dayLoad(input, day), Planner.dayLoad(input, day), "load of $day")
        }
    }
}
