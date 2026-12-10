package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.Priority
import app.stow.domain.TaskId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-7 placement order (AC-15). Expected values come from spec 001 AC-15 and the
 * *Tasks* spec section "Which task goes first": when several occurrences need a
 * slot they are placed one at a time in this order:
 *
 * 1. priority: High, then Normal, then Low;
 * 2. the nearest Done by date (one with a Done by date before one without);
 * 3. the most times moved already;
 * 4. lighter (lower energy) before heavier;
 * 5. otherwise in the order they were planned (here: the order of the input list).
 *
 * Expected API (Order.kt, package app.stow.planner; plan.md: "Comparator for
 * placement order"):
 *
 *     internal fun placementOrder(tasks: List<Task>): Comparator<Occurrence>
 *
 * It looks up each occurrence's task in [tasks]. Occurrences equal on keys 1-4
 * compare as equal (or by planned order), so a stable sort keeps planned order.
 *
 * Expected API (Planner.kt, as in plan.md):
 *
 *     fun Planner.replan(input: PlanInput): PlanResult   // PlanResult.occurrences: List<Occurrence>
 *
 * The replan scenarios: it is Tuesday 15 December 2026 at 22:00, the end of the
 * user's day, so every movable task left open on Tuesday is re-planned. Each day
 * holds 8 energy points and 4 tasks. Wednesday already holds 3 Anchored tasks,
 * so it has room for exactly one more task; Thursday is empty. Whichever task is
 * placed first gets Wednesday and the next one gets Thursday. Thursday is 2 days
 * away and every Done by date is met either way, so no task may move others
 * aside (AC-16) and the order alone decides.
 */
class OrderTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))

    /** Tuesday 22:00; Wednesday has room for one more task, Thursday is empty. */
    private fun oneSpotOnWednesday(): PlanScenario =
        PlanScenario(endOfTuesday, DayLimit(energy = 8, tasks = 4)).apply {
            anchoredTasks("Wednesday anchored", wednesday, count = 3)
        }

    private fun PlanScenario.assertFirstThenSecond(
        first: TaskId,
        second: TaskId,
    ) {
        val result = replan()
        assertEquals(wednesday, result.dateOf(first), "${first.value} should be placed first, on Wednesday")
        assertEquals(thursday, result.dateOf(second), "${second.value} should be placed second, on Thursday")
    }

    // ------------------------------------------------------------ 1 priority

    @Test
    fun `AC-15 places a High task before a Normal task`() {
        val scenario = oneSpotOnWednesday()
        val normal = scenario.chore("Laundry", tuesday, priority = Priority.NORMAL)
        val high = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)

        scenario.assertFirstThenSecond(first = high, second = normal)
    }

    @Test
    fun `AC-15 places a Normal task before a Low task`() {
        val scenario = oneSpotOnWednesday()
        val low = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        val normal = scenario.chore("Laundry", tuesday, priority = Priority.NORMAL)

        scenario.assertFirstThenSecond(first = normal, second = low)
    }

    @Test
    fun `AC-15 places a higher priority task first even when a lower one has a nearer Done by date`() {
        val scenario = oneSpotOnWednesday()
        // Low with Done by Thursday still meets it on Thursday, so it needs no room made.
        val low = scenario.chore("Call the bank", tuesday, priority = Priority.LOW, doneBy = thursday)
        val normal = scenario.chore("Laundry", tuesday, priority = Priority.NORMAL)

        scenario.assertFirstThenSecond(first = normal, second = low)
    }

    // ------------------------------------------------------------ 2 Done by

    @Test
    fun `AC-15 places the task with the nearest Done by date first among equal priority`() {
        val scenario = oneSpotOnWednesday()
        val bySaturday = scenario.chore("Return the parcel", tuesday, doneBy = saturday)
        val byFriday = scenario.chore("Call the bank", tuesday, doneBy = friday)

        scenario.assertFirstThenSecond(first = byFriday, second = bySaturday)
    }

    @Test
    fun `AC-15 places a task with a Done by date before one without`() {
        val scenario = oneSpotOnWednesday()
        val noDoneBy = scenario.chore("Laundry", tuesday)
        val byFriday = scenario.chore("Call the bank", tuesday, doneBy = friday)

        scenario.assertFirstThenSecond(first = byFriday, second = noDoneBy)
    }

    @Test
    fun `AC-15 places a nearer Done by date before more times moved`() {
        val scenario = oneSpotOnWednesday()
        val movedTwice = scenario.chore("Vacuuming", tuesday, moveCount = 2)
        val byFriday = scenario.chore("Call the bank", tuesday, doneBy = friday)

        scenario.assertFirstThenSecond(first = byFriday, second = movedTwice)
    }

    // ------------------------------------------------------------ 3 times moved

    @Test
    fun `AC-15 places the task moved most times first among equal priority and Done by`() {
        val scenario = oneSpotOnWednesday()
        val neverMoved = scenario.chore("Laundry", tuesday, moveCount = 0)
        val movedTwice = scenario.chore("Vacuuming", tuesday, moveCount = 2)

        scenario.assertFirstThenSecond(first = movedTwice, second = neverMoved)
    }

    @Test
    fun `AC-15 places more times moved before lower energy`() {
        val scenario = oneSpotOnWednesday()
        val light = scenario.chore("Water the plants", tuesday, energy = 1, moveCount = 0)
        val heavyMoved = scenario.chore("Vacuuming", tuesday, energy = 3, moveCount = 1)

        scenario.assertFirstThenSecond(first = heavyMoved, second = light)
    }

    // ------------------------------------------------------------ 4 energy

    @Test
    fun `AC-15 places the lighter task first among equal priority Done by and moves`() {
        val scenario = oneSpotOnWednesday()
        val heavy = scenario.chore("Vacuuming", tuesday, energy = 3)
        val light = scenario.chore("Water the plants", tuesday, energy = 1)

        scenario.assertFirstThenSecond(first = light, second = heavy)
    }

    // ------------------------------------------------------------ 5 planned order

    @Test
    fun `AC-15 places otherwise equal tasks in the order they were planned`() {
        val scenario = oneSpotOnWednesday()
        // Ids sort the other way round, so only the planned order puts "zz-first" first.
        val first = scenario.chore("zz-first", tuesday)
        val second = scenario.chore("aa-second", tuesday)

        scenario.assertFirstThenSecond(first = first, second = second)
    }

    @Test
    fun `AC-15 places otherwise equal tasks by their old planned time not by their place in the list`() {
        val scenario = oneSpotOnWednesday()
        // Review follow-up: "planned order" is the occurrence's old date and time,
        // earlier first. Both were planned on Tuesday; the 18:00 one is listed first.
        val evening = scenario.fixedChore("Evening walk", tuesday, LocalTime(18, 0))
        val morning = scenario.fixedChore("Morning stretch", tuesday, LocalTime(9, 0))

        scenario.assertFirstThenSecond(first = morning, second = evening)
    }

    // ------------------------------------------------------------ the comparator

    @Test
    fun `AC-15 placement order sorts by priority then Done by then moves then energy then planned order`() {
        val scenario = PlanScenario(endOfTuesday, DayLimit(energy = 8, tasks = 6))
        // Added deliberately out of order; "plain first" is planned before "plain second".
        val low = scenario.chore("low with nearest Done by", tuesday, priority = Priority.LOW, doneBy = wednesday)
        val plainFirst = scenario.chore("plain first", tuesday, energy = 2)
        val movedOnceHeavy = scenario.chore("moved once heavy", tuesday, energy = 3, moveCount = 1)
        val bySaturday = scenario.chore("Done by Saturday", tuesday, doneBy = saturday)
        val movedOnceLight = scenario.chore("moved once light", tuesday, energy = 1, moveCount = 1)
        val high = scenario.chore("high", tuesday, priority = Priority.HIGH)
        val plainSecond = scenario.chore("plain second", tuesday, energy = 2)
        val movedTwice = scenario.chore("moved twice", tuesday, energy = 3, moveCount = 2)
        val byFriday = scenario.chore("Done by Friday", tuesday, doneBy = friday)

        val input = scenario.input()
        val sorted: List<Occurrence> = input.occurrences.sortedWith(placementOrder(input.tasks))

        assertEquals(
            listOf(
                high,
                byFriday,
                bySaturday,
                movedTwice,
                movedOnceLight,
                movedOnceHeavy,
                plainFirst,
                plainSecond,
                low,
            ),
            sorted.map { it.taskId },
        )
    }
}
