package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-7 making room (AC-16). Expected values come from spec 001 AC-16 and the
 * *Tasks* spec section "Making room for a more important task" and decided
 * questions 4 and 5:
 *
 * - an occurrence that cannot otherwise be placed in time may move lower
 *   priority, movable occurrences aside: "in time" fails when it would miss its
 *   Done by date, or when it is High and its nearest slot is more than 2 days away;
 * - it moves as few as possible, lowest priority and those without a Done by first;
 * - never Anchored occurrences (tasks spec: Anchored tasks never move), never
 *   hand-placed occurrences, never occurrences on today;
 * - a moved-aside occurrence is placed again by the same rules but cannot move
 *   others in turn (one level only).
 *
 * Expected API (Planner.kt, as in plan.md); Room.kt holds the making-room logic,
 * whose internal shape is left to the implementer:
 *
 *     fun Planner.replan(input: PlanInput): PlanResult   // PlanResult.occurrences: List<Occurrence>
 *
 * Only days are asserted, never times on a later day (open issues #17, #18, #19).
 * Where a test needs an occurrence that cannot be placed at all, its end place is
 * not asserted, because the waiting list and the Done by fallback are T-8 (AC-17,
 * AC-18).
 *
 * The days: Tuesday 15 to Saturday 19 December 2026. Unless a test says otherwise
 * it is Tuesday at 22:00, the end of the user's day, so movable tasks left open on
 * Tuesday are re-planned and the nearest possible day is Wednesday (1 day away).
 * Thursday is 2 days away, Friday 3 and Saturday 4. Each day holds 8 energy
 * points and 4 tasks; a day "full of Anchored tasks" holds 4 Anchored tasks.
 */
class RoomTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))
    private val eightPointsFourTasks = DayLimit(energy = 8, tasks = 4)

    private fun scenario(now: Now = endOfTuesday): PlanScenario = PlanScenario(now, eightPointsFourTasks)

    private fun PlanScenario.fullOfAnchored(day: LocalDate) {
        anchoredTasks("Anchored on $day", day, count = 4)
    }

    // ------------------------------------------------------------ when a High task may make room

    @Test
    fun `AC-16 lets a High task move a Low task aside when its nearest slot is 3 days away`() {
        val scenario = scenario()
        // Wednesday: 3 Anchored and the Low task, full. Thursday: full of Anchored. Friday: empty.
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val photos = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW)
        scenario.fullOfAnchored(thursday)
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)

        val result = scenario.replan()

        assertEquals(wednesday, result.dateOf(form), "the High task takes the Low task's place on Wednesday")
        assertEquals(friday, result.dateOf(photos), "the Low task is placed again in the nearest slot that fits")
    }

    @Test
    fun `AC-16 does not let a High task move others aside when its nearest slot is exactly 2 days away`() {
        val scenario = scenario()
        // Wednesday: 3 Anchored and the Low task, full. Thursday: empty, 2 days away.
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val photos = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW)
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)
        val photosBefore = scenario.occurrence(photos)

        val result = scenario.replan()

        assertEquals(thursday, result.dateOf(form))
        result.assertUntouched(photosBefore)
    }

    @Test
    fun `AC-16 does not let a Normal task without Done by move others aside however far its nearest slot`() {
        val scenario = scenario()
        // Wednesday to Friday each hold 3 Anchored and one Low task. Saturday: empty, 4 days away.
        val lows =
            listOf(wednesday, thursday, friday).map { day ->
                scenario.anchoredTasks("Anchored on $day", day, count = 3)
                scenario.chore("Low on $day", day, priority = Priority.LOW)
            }
        val laundry = scenario.chore("Laundry", tuesday, priority = Priority.NORMAL)
        val lowsBefore = lows.map(scenario::occurrence)

        val result = scenario.replan()

        assertEquals(saturday, result.dateOf(laundry))
        lowsBefore.forEach(result::assertUntouched)
    }

    // ------------------------------------------------------------ when a Done by date may make room

    @Test
    fun `AC-16 lets a task that would miss its Done by date move a lower priority task aside`() {
        val scenario = scenario()
        // As in the *Tasks* worked example "priority and the waiting list": the day before
        // the Done by date is full, so a less important task there moves on.
        scenario.fullOfAnchored(wednesday)
        scenario.anchoredTasks("Thursday anchored", thursday, count = 3)
        val photos = scenario.chore("Sort old photos", thursday, priority = Priority.LOW)
        val bank = scenario.chore("Call the bank", tuesday, priority = Priority.NORMAL, doneBy = thursday)

        val result = scenario.replan()

        assertEquals(thursday, result.dateOf(bank), "the task is placed by its Done by date")
        assertEquals(friday, result.dateOf(photos), "the Low task is placed again in the nearest slot that fits")
    }

    @Test
    fun `AC-16 does not let a task move others aside when it still meets its Done by date`() {
        val scenario = scenario()
        // Wednesday: 3 Anchored and the Low task, full. Thursday: empty, still before Done by Friday.
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val photos = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW)
        val bank = scenario.chore("Call the bank", tuesday, priority = Priority.NORMAL, doneBy = friday)
        val photosBefore = scenario.occurrence(photos)

        val result = scenario.replan()

        assertEquals(thursday, result.dateOf(bank))
        result.assertUntouched(photosBefore)
    }

    // ------------------------------------------------------------ what may be moved aside

    @Test
    fun `AC-16 never moves aside a task of the same priority`() {
        val scenario = scenario()
        // A Normal task that would miss its Done by Thursday; Thursday holds another Normal task.
        scenario.fullOfAnchored(wednesday)
        scenario.anchoredTasks("Thursday anchored", thursday, count = 3)
        val laundry = scenario.chore("Laundry", thursday, priority = Priority.NORMAL)
        scenario.chore("Call the bank", tuesday, priority = Priority.NORMAL, doneBy = thursday)
        val laundryBefore = scenario.occurrence(laundry)

        val result = scenario.replan()

        result.assertUntouched(laundryBefore)
    }

    @Test
    fun `AC-16 never moves aside a task of higher priority`() {
        val scenario = scenario()
        // A High task whose nearest slot is Saturday; Wednesday to Friday hold other High tasks.
        val others =
            listOf(wednesday, thursday, friday).map { day ->
                scenario.anchoredTasks("Anchored on $day", day, count = 3)
                scenario.chore("High on $day", day, priority = Priority.HIGH)
            }
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)
        val othersBefore = others.map(scenario::occurrence)

        val result = scenario.replan()

        assertEquals(saturday, result.dateOf(form))
        othersBefore.forEach(result::assertUntouched)
    }

    @Test
    fun `AC-16 never moves an Anchored task aside even when it has Low priority`() {
        val scenario = scenario()
        // Wednesday to Friday are full of Anchored tasks with Low priority. Saturday: empty.
        val anchored =
            listOf(wednesday, thursday, friday).flatMap { day ->
                (1..4).map { scenario.anchored("Anchored $it on $day", day, priority = Priority.LOW) }
            }
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)
        val anchoredBefore = anchored.map(scenario::occurrence)

        val result = scenario.replan()

        assertEquals(saturday, result.dateOf(form))
        anchoredBefore.forEach(result::assertUntouched)
    }

    @Test
    fun `AC-16 never moves an Anchored task aside for a task that would miss its Done by date`() {
        val scenario = scenario()
        // Wednesday and Thursday are full of Anchored tasks with Low priority; Done by is Thursday.
        val anchored =
            listOf(wednesday, thursday).flatMap { day ->
                (1..4).map { scenario.anchored("Anchored $it on $day", day, priority = Priority.LOW) }
            }
        scenario.chore("Call the bank", tuesday, priority = Priority.HIGH, doneBy = thursday)
        val anchoredBefore = anchored.map(scenario::occurrence)

        val result = scenario.replan()

        anchoredBefore.forEach(result::assertUntouched)
    }

    @Test
    fun `AC-16 never moves aside a hand-placed task`() {
        val scenario = scenario()
        // Wednesday to Friday each hold 3 Anchored and one hand-placed Low task. Saturday: empty.
        val handPlaced =
            listOf(wednesday, thursday, friday).map { day ->
                scenario.anchoredTasks("Anchored on $day", day, count = 3)
                scenario.chore("Hand-placed on $day", day, priority = Priority.LOW, handPlaced = true)
            }
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)
        val handPlacedBefore = handPlaced.map(scenario::occurrence)

        val result = scenario.replan()

        assertEquals(saturday, result.dateOf(form))
        handPlacedBefore.forEach(result::assertUntouched)
    }

    @Test
    fun `AC-16 never moves aside a task on today`() {
        // Tuesday 10:00. The High task was due at 08:00 and its grace period has passed, with "The same day".
        val scenario = PlanScenario(Now(tuesday, LocalTime(10, 0)), eightPointsFourTasks, sameDaySettings)
        // Tuesday is full without the High task: 3 Anchored and a Low task still open for today.
        scenario.anchoredTasks("Tuesday anchored", tuesday, count = 3)
        val photos = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        val form = scenario.fixedChore("Housing form", tuesday, LocalTime(8, 0), priority = Priority.HIGH)
        // Wednesday and Thursday are full of Anchored tasks; Friday, 3 days away, is empty.
        scenario.fullOfAnchored(wednesday)
        scenario.fullOfAnchored(thursday)
        val photosBefore = scenario.occurrence(photos)

        val result = scenario.replan()

        assertEquals(friday, result.dateOf(form))
        result.assertUntouched(photosBefore)
    }

    // ------------------------------------------------------------ which ones are moved aside

    @Test
    fun `AC-16 moves the lowest priority task aside first`() {
        val scenario = scenario()
        // Wednesday: 2 Anchored, a Normal and a Low task, full. Thursday and Friday: full of Anchored.
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 2)
        val laundry = scenario.chore("Laundry", wednesday, priority = Priority.NORMAL)
        val photos = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW)
        scenario.fullOfAnchored(thursday)
        scenario.fullOfAnchored(friday)
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)
        val laundryBefore = scenario.occurrence(laundry)

        val result = scenario.replan()

        assertEquals(wednesday, result.dateOf(form))
        assertEquals(saturday, result.dateOf(photos))
        result.assertUntouched(laundryBefore)
    }

    @Test
    fun `AC-16 moves a task without Done by aside before one with a Done by date`() {
        val scenario = scenario()
        // Wednesday: 2 Anchored and two Low tasks, one with a Done by date far ahead, full.
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 2)
        val nextSaturday = LocalDate(2026, 12, 26)
        val withDoneBy = scenario.chore("Library card", wednesday, priority = Priority.LOW, doneBy = nextSaturday)
        val withoutDoneBy = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW)
        scenario.fullOfAnchored(thursday)
        scenario.fullOfAnchored(friday)
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)
        val withDoneByBefore = scenario.occurrence(withDoneBy)

        val result = scenario.replan()

        assertEquals(wednesday, result.dateOf(form))
        assertEquals(saturday, result.dateOf(withoutDoneBy))
        result.assertUntouched(withDoneByBefore)
    }

    @Test
    fun `AC-16 moves as few tasks aside as possible`() {
        // 8 points and 6 tasks a day. Wednesday holds 8 points: an Anchored task of 2,
        // three Low tasks of 1 and one Low task of 3. The High task needs 3 points:
        // moving the single 3-point task is enough, so the three 1-point tasks stay.
        val scenario = PlanScenario(endOfTuesday, DayLimit(energy = 8, tasks = 6))
        scenario.anchored("Wednesday anchored", wednesday, energy = 2)
        val small = (1..3).map { scenario.chore("Small $it", wednesday, priority = Priority.LOW, energy = 1) }
        val big = scenario.chore("Big", wednesday, priority = Priority.LOW, energy = 3)
        listOf(thursday, friday).forEach { day ->
            scenario.anchored("Anchored A on $day", day, energy = 3)
            scenario.anchored("Anchored B on $day", day, energy = 3)
            scenario.anchored("Anchored C on $day", day, energy = 2)
        }
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH, energy = 3)
        val smallBefore = small.map(scenario::occurrence)

        val result = scenario.replan()

        assertEquals(wednesday, result.dateOf(form))
        assertEquals(saturday, result.dateOf(big))
        smallBefore.forEach(result::assertUntouched)
    }

    @Test
    fun `AC-16 places a moved-aside task again as Planned with one more move`() {
        val scenario = scenario()
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val photos = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW, moveCount = 1)
        scenario.fullOfAnchored(thursday)
        scenario.chore("Housing form", tuesday, priority = Priority.HIGH)

        val moved = scenario.replan().planned(photos)

        assertEquals(friday, moved.date)
        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        assertEquals(2, moved.moveCount)
    }

    // ------------------------------------------------------------ one level only

    @Test
    fun `AC-16 does not let a moved-aside task move others aside in turn`() {
        // The High task (3 points) can only get room on Wednesday, by moving the bank call aside.
        // The bank call (Normal, 1 point, Done by Thursday) then finds no slot by Thursday;
        // where it goes then (waiting list or its Done by day) is T-8 and not asserted.
        // On its own it could move the Low task off Thursday, but as a moved-aside task it may not.
        // Moving the Low task would free only 1 point on Thursday: too little for the High task.
        val scenario = scenario()
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        scenario.chore("Call the bank", wednesday, priority = Priority.NORMAL, doneBy = thursday)
        scenario.anchored("Thursday anchored A", thursday, energy = 3)
        scenario.anchored("Thursday anchored B", thursday, energy = 3)
        scenario.anchored("Thursday anchored C", thursday, energy = 1)
        val photos = scenario.chore("Sort old photos", thursday, priority = Priority.LOW, energy = 1)
        scenario.fullOfAnchored(friday)
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH, energy = 3)
        val photosBefore = scenario.occurrence(photos)

        val result = scenario.replan()

        assertEquals(wednesday, result.dateOf(form), "the High task takes the bank call's place")
        result.assertUntouched(photosBefore)
    }
}
