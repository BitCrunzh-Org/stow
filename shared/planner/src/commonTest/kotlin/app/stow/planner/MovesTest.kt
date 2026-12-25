package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-10 moves and undo (AC-21). Expected values come from spec 001 AC-21 and the
 * *Tasks* spec section "Push the rest of the day, manual moves and history":
 *
 * - every move the planner makes is returned with its old day and time, its new
 *   day and time, its reason (automatic, push, by hand, made room for a task)
 *   and its actor;
 * - undoing an automatic move puts the occurrence back on its old day as
 *   Planned, or on today if that day has passed.
 *
 * Expected API (Moves.kt / Planner.kt, as in plan.md):
 *
 *     fun Planner.undoMoves(input: PlanInput, moves: List<Move>): PlanResult
 *
 * [input] holds the occurrences as they are now, after the moves; [moves] are
 * the moves to undo, as the planner returned them.
 *
 * Push moves (reason Push) are tested in [PushTest]. By-hand moves are not
 * tested: plan.md lists the reason ByHand but no function that makes a manual move.
 * Times on a later day are never asserted (open issues #17, #18, #19); a move's
 * new time is only checked against the occurrence it moved.
 *
 * The days: Tuesday 15 to Friday 18 December 2026. Each day holds 8 energy
 * points and 4 tasks.
 */
class MovesTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)

    private val tuesdayLateMorning = Now(tuesday, LocalTime(11, 30))
    private val tuesdayNoon = Now(tuesday, LocalTime(12, 0))
    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))
    private val thursdayMorning = Now(thursday, LocalTime(9, 0))
    private val wednesdayMorning = Now(wednesday, LocalTime(10, 0))

    private val eightPointsFourTasks = DayLimit(energy = 8, tasks = 4)

    private fun scenario(now: Now): PlanScenario = PlanScenario(now, eightPointsFourTasks, sameDaySettings)

    /**
     * Tuesday at 11:30: "Call the plumber" was at 10:00, Normal, energy 2, and is
     * not done; with "The same day" for missed tasks it is due for re-planning, as its
     * 30 minutes and the grace period of 30 are over. The
     * rest of Tuesday already holds 7 points of Anchored tasks, so it no longer
     * fits today. Wednesday is empty.
     */
    private fun missedCallOnFullTuesday(now: Now = tuesdayLateMorning): Pair<PlanScenario, TaskId> {
        val scenario = scenario(now)
        scenario.anchored("Tuesday work", tuesday, energy = 3)
        scenario.anchored("Tuesday school run", tuesday, energy = 3)
        scenario.anchored("Tuesday medicine", tuesday, energy = 1)
        val plumber = scenario.fixedChore("Call the plumber", tuesday, LocalTime(10, 0), energy = 2)
        return scenario to plumber
    }

    // ------------------------------------------------------------ what a move records

    @Test
    fun `AC-21 records an automatic move with its old slot and new day and its reason and actor`() {
        val (scenario, plumber) = missedCallOnFullTuesday()

        val result = scenario.result()

        val move = result.moves.single { it.taskId == plumber }
        val moved = Replanned(result.occurrences).planned(plumber)
        assertEquals(Slot(tuesday, LocalTime(10, 0)), move.from, "old day and time")
        assertEquals(wednesday, moved.date, "Tuesday has no room left, so it moves to Wednesday")
        assertEquals(Slot(moved.date, moved.time), move.to, "new day and time, as the occurrence now has them")
        assertEquals(MoveReason.Automatic, move.reason)
        assertEquals(Actor.PLANNER, move.actor)
    }

    @Test
    fun `AC-21 records a task moved aside with reason made room for the task that took its place`() {
        val scenario = scenario(endOfTuesday)
        // As in RoomTest: Wednesday holds 3 Anchored and the Low task; Thursday is full of
        // Anchored tasks; Friday is empty. The High task's nearest slot is 3 days away.
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val photos = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW)
        scenario.anchoredTasks("Thursday anchored", thursday, count = 4)
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)

        val moves = scenario.result().moves

        assertEquals(
            listOf(Move(form, Slot(tuesday, null), Slot(wednesday, null), MoveReason.Automatic, Actor.PLANNER)),
            moves.filter { it.taskId == form },
        )
        val madeRoom = MoveReason.MadeRoomFor(form)
        assertEquals(
            listOf(Move(photos, Slot(wednesday, null), Slot(friday, null), madeRoom, Actor.PLANNER)),
            moves.filter { it.taskId == photos },
        )
    }

    // ------------------------------------------------------------ undoing an automatic move

    @Test
    fun `AC-21 undoing an automatic move the same day puts the task back on its old day as Planned`() {
        val (scenario, plumber) = missedCallOnFullTuesday()
        val replanned = scenario.result()
        val stillTuesday = scenario.input().copy(now = tuesdayNoon, occurrences = replanned.occurrences)
        val move = replanned.moves.single { it.taskId == plumber }

        val undone = Replanned(Planner.undoMoves(stillTuesday, listOf(move)).occurrences)

        assertEquals(tuesday, undone.dateOf(plumber))
        assertEquals(OccurrenceStatus.PLANNED, undone.planned(plumber).status)
    }

    @Test
    fun `AC-21 undoing an automatic move after its old day has passed puts the task on today as Planned`() {
        // It is Thursday morning. Laundry was moved automatically from Tuesday to Friday.
        val scenario = scenario(thursdayMorning)
        val laundry = scenario.chore("Laundry", friday, energy = 2, moveCount = 1)
        val move = Move(laundry, Slot(tuesday, null), Slot(friday, null), MoveReason.Automatic, Actor.PLANNER)

        val undone = Replanned(Planner.undoMoves(scenario.input(), listOf(move)).occurrences)

        assertEquals(thursday, undone.dateOf(laundry), "Tuesday has passed, so it comes back on today")
        assertEquals(OccurrenceStatus.PLANNED, undone.planned(laundry).status)
    }

    @Test
    fun `AC-21 undoing an automatic move to the waiting list puts the task back as Planned on today`() {
        // It is Wednesday morning. Sort old photos found no slot at the end of Tuesday and is waiting.
        val scenario = scenario(wednesdayMorning)
        val photos =
            scenario.chore(
                "Sort old photos",
                tuesday,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(tuesday, LocalTime(22, 0)),
            )
        val move = Move(photos, Slot(tuesday, null), MoveTarget.Waiting, MoveReason.Automatic, Actor.PLANNER)

        val undone = Replanned(Planner.undoMoves(scenario.input(), listOf(move)).occurrences)

        assertEquals(wednesday, undone.dateOf(photos), "Tuesday has passed, so it comes back on today")
        assertEquals(OccurrenceStatus.PLANNED, undone.only(photos).status)
    }

    @Test
    fun `AC-21 undoing one move leaves other moved tasks where they are`() {
        // It is Thursday morning. Laundry and Shopping were both moved automatically from Tuesday to Friday.
        val scenario = scenario(thursdayMorning)
        val laundry = scenario.chore("Laundry", friday, energy = 2, moveCount = 1)
        val shopping = scenario.chore("Shopping", friday, energy = 2, moveCount = 1)
        val shoppingBefore = scenario.occurrence(shopping)
        val undoLaundry = Move(laundry, Slot(tuesday, null), Slot(friday, null), MoveReason.Automatic, Actor.PLANNER)

        val undone = Replanned(Planner.undoMoves(scenario.input(), listOf(undoLaundry)).occurrences)

        assertEquals(thursday, undone.dateOf(laundry))
        undone.assertUntouched(shoppingBefore)
    }
}
