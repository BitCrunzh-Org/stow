package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-31 postpone to another day (spec 003 AC-24 "Another day", AC-47; OQ-2 (a)
 * #71). Expected values come from spec 003 AC-47 and the *Tasks* spec
 * sections "Finding a slot" and "Push the rest of the day":
 *
 * - one occurrence is re-planned at once by the push rules, searching from
 *   tomorrow: it lands on the first day with room, or on the waiting list;
 * - only that occurrence moves; nothing else on today or in its series does;
 * - its move has the reason "postponed" (Udsat);
 * - an Anchored occurrence is refused (CLAUDE.md "Anchored tasks never move");
 * - Undo brings it back;
 * - the function is pure and deterministic, with "now" passed in.
 *
 * Expected API (plan.md "Postpone to another day"):
 *
 *     fun Planner.postponeToAnotherDay(input: PlanInput, occurrence: Occurrence, now: Now): PlanResult
 *     MoveReason.Postponed   // the reason on the move it makes
 *
 * [occurrence] is one of `input.occurrences`. The tests always pass the same
 * "now" as `input.now`. How the Anchored refusal looks (an exception or an
 * unchanged result) is not given by the plan, so either is accepted, as long
 * as nothing moves. Only days and statuses are asserted for occurrences on
 * later days, never their times (open issues #17, #18, #19). The move's actor
 * is not asserted here: the planner's [Actor] has only PLANNER, and AC-47's
 * actor USER is checked where the move is stored (server tests).
 *
 * The days: Tuesday 15 December 2026 onward. It is Tuesday at 15:00. Each day
 * holds 8 energy points and 6 tasks.
 */
class PostponeToAnotherDayTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val nextTuesday = LocalDate(2026, 12, 22)

    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))
    private val eightPointsSixTasks = DayLimit(energy = 8, tasks = 6)

    private fun scenario(limit: DayLimit = eightPointsSixTasks): PlanScenario = PlanScenario(tuesdayAfternoon, limit)

    private fun PlanScenario.postpone(id: TaskId): PlanResult {
        val input = input()
        return Planner.postponeToAnotherDay(input, occurrence(id), input.now)
    }

    /** Medicine at 20:00 today: Daily care, Anchored, at a fixed time. */
    private fun PlanScenario.eveningMedicine(): TaskId {
        val task =
            Task.create(
                id = TaskId("Medicine 20:00"),
                title = "Medicine 20:00",
                date = tuesday,
                type = TaskType.DAILY_CARE,
                timeMode = TimeMode.FIXED_TIME,
                time = LocalTime(20, 0),
                anchored = true,
                energy = Energy(1),
                repeat = RepeatRule.None,
            )
        return series(task, listOf(Occurrence(task.id, tuesday, LocalTime(20, 0))))
    }

    /** Fills every day from Wednesday to well past the 14-day look-ahead with [perDay] Anchored tasks. */
    private fun PlanScenario.fillLaterDays(perDay: Int) {
        var day = wednesday
        val pastLookAhead = tuesday.plus(16, DateTimeUnit.DAY)
        while (day <= pastLookAhead) {
            anchoredTasks("Anchored on $day", day, count = perDay)
            day = day.plus(1, DateTimeUnit.DAY)
        }
    }

    // ------------------------------------------------------------ where it lands

    @Test
    fun `AC-47 puts a task postponed today on tomorrow when tomorrow has room`() {
        val scenario = scenario()
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)

        val result = Replanned(scenario.postpone(laundry).occurrences)

        assertEquals(wednesday, result.dateOf(laundry))
    }

    @Test
    fun `AC-47 never puts a postponed task later today even when today has room`() {
        val scenario = scenario()
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))

        val result = Replanned(scenario.postpone(call).occurrences)

        assertEquals(wednesday, result.dateOf(call), "searching starts tomorrow, not later today")
    }

    @Test
    fun `AC-47 skips a tomorrow that already holds its 6 tasks and lands on the day after`() {
        val scenario = scenario()
        scenario.anchoredTasks("Wednesday", wednesday, count = 6)
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)

        val result = Replanned(scenario.postpone(laundry).occurrences)

        assertEquals(thursday, result.dateOf(laundry))
    }

    @Test
    fun `AC-47 skips a tomorrow without energy left for the task and lands on the day after`() {
        // Wednesday already holds 7 of its 8 points; Laundry needs 2.
        val scenario = scenario()
        scenario.anchored("Wednesday class", wednesday, energy = 3)
        scenario.anchored("Wednesday visit", wednesday, energy = 3)
        scenario.anchored("Wednesday walk", wednesday, energy = 1)
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)

        val result = Replanned(scenario.postpone(laundry).occurrences)

        assertEquals(thursday, result.dateOf(laundry))
    }

    @Test
    fun `AC-47 puts a postponed task on the waiting list when no day in the look-ahead has room`() {
        // Each day holds 8 points and 2 tasks; every later day already holds 2 Anchored tasks.
        val scenario = scenario(DayLimit(energy = 8, tasks = 2))
        scenario.fillLaterDays(perDay = 2)
        val photos = scenario.chore("Sort old photos", tuesday)

        val waiting = Replanned(scenario.postpone(photos).occurrences).only(photos)

        assertEquals(OccurrenceStatus.WAITING, waiting.status)
        assertEquals(LocalDateTime(tuesday, LocalTime(15, 0)), waiting.waitingSince, "waiting since now")
    }

    @Test
    fun `AC-47 keeps a postponed task Planned and counts the move`() {
        val scenario = scenario()
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)

        val moved = Replanned(scenario.postpone(laundry).occurrences).planned(laundry)

        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        assertEquals(1, moved.moveCount)
    }

    @Test
    fun `AC-47 postpones a task with auto-move off because the user asked for it`() {
        val scenario = scenario()
        val task =
            Task.create(
                id = TaskId("Answer the letter"),
                title = "Answer the letter",
                date = tuesday,
                anchored = false,
                energy = Energy(1),
                repeat = RepeatRule.None,
                autoMoveOff = true,
            )
        val letter = scenario.series(task, listOf(Occurrence(task.id, tuesday, null)))

        val result = Replanned(scenario.postpone(letter).occurrences)

        assertEquals(wednesday, result.dateOf(letter))
    }

    // ------------------------------------------------------------ only this one occurrence

    @Test
    fun `AC-47 leaves the other tasks left today where they are`() {
        val scenario = scenario()
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)
        val shopping = scenario.chore("Shopping", tuesday, energy = 2)
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))
        val before = listOf(shopping, call).map(scenario::occurrence)

        val result = Replanned(scenario.postpone(laundry).occurrences)

        before.forEach(result::assertUntouched)
    }

    @Test
    fun `AC-47 postpones only this time of a weekly task and leaves next week's where it is`() {
        val scenario = scenario()
        val task =
            Task.create(
                id = TaskId("Water the plants"),
                title = "Water the plants",
                date = tuesday,
                anchored = false,
                energy = Energy(1),
                repeat = RepeatRule.Weekdays(setOf(DayOfWeek.TUESDAY)),
            )
        val thisWeek = Occurrence(task.id, tuesday, null)
        val nextWeek = Occurrence(task.id, nextTuesday, null)
        scenario.series(task, listOf(thisWeek, nextWeek))

        val result =
            Planner.postponeToAnotherDay(scenario.input(), thisWeek, tuesdayAfternoon).occurrences.filter {
                it.taskId == task.id
            }

        assertTrue(nextWeek in result, "next Tuesday's time is untouched: $result")
        val postponed = result.single { it != nextWeek }
        assertEquals(wednesday, postponed.date)
        assertEquals(OccurrenceStatus.PLANNED, postponed.status)
    }

    // ------------------------------------------------------------ the move and its reason

    @Test
    fun `AC-47 records one move with reason postponed from its slot today to its new day`() {
        val scenario = scenario()
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))
        scenario.chore("Shopping", tuesday)

        val result = scenario.postpone(call)

        val move = result.moves.single()
        assertEquals(call, move.taskId)
        assertEquals(MoveReason.Postponed, move.reason)
        assertEquals(Slot(tuesday, LocalTime(18, 0)), move.from)
        val to = move.to
        assertTrue(to is Slot, "moved to a slot, not $to")
        assertEquals(wednesday, to.date)
    }

    @Test
    fun `AC-47 records a move to the waiting list with reason postponed`() {
        val scenario = scenario(DayLimit(energy = 8, tasks = 2))
        scenario.fillLaterDays(perDay = 2)
        val photos = scenario.chore("Sort old photos", tuesday)

        val move = scenario.postpone(photos).moves.single()

        assertEquals(photos, move.taskId)
        assertEquals(MoveTarget.Waiting, move.to)
        assertEquals(MoveReason.Postponed, move.reason)
        assertEquals(Slot(tuesday, null), move.from)
    }

    // ------------------------------------------------------------ Anchored is refused

    @Test
    fun `AC-47 refuses to postpone an Anchored task and moves nothing`() {
        val scenario = scenario()
        val medicine = scenario.eveningMedicine()
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)
        val before = scenario.input().occurrences

        val outcome = runCatching { scenario.postpone(medicine) }

        // Refusing may be an exception or an unchanged result; either way nothing moves.
        outcome.getOrNull()?.let { result ->
            assertEquals(emptyList(), result.moves, "no move for an Anchored task")
            assertEquals(before, result.occurrences, "the medicine and laundry stay as they were")
        }
        Replanned(before).assertUntouched(scenario.occurrence(medicine))
        Replanned(before).assertUntouched(scenario.occurrence(laundry))
    }

    // ------------------------------------------------------------ T-31a: later days and other statuses

    @Test
    fun `AC-47 postpones a task already on Thursday from Friday and never earlier`() {
        // Wednesday and Thursday have room, but the task already sits on Thursday.
        val scenario = scenario()
        val laundry = scenario.chore("Laundry", thursday, energy = 2)

        val result = Replanned(scenario.postpone(laundry).occurrences)

        assertEquals(friday, result.dateOf(laundry), "searching starts the day after its own day")
    }

    @Test
    fun `AC-47 refuses to postpone a task on the waiting list and moves nothing`() {
        val scenario = scenario()
        val photos =
            scenario.chore(
                "Sort old photos",
                tuesday,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(2026, 12, 14, 22, 0),
            )
        val before = scenario.input().occurrences

        val outcome = runCatching { scenario.postpone(photos) }

        outcome.getOrNull()?.let { result ->
            assertEquals(emptyList(), result.moves, "no move for a waiting task")
            assertEquals(before, result.occurrences, "the waiting task stays as it was")
        }
    }

    // ------------------------------------------------------------ Undo and staying off today

    @Test
    fun `AC-47 undo the same day brings a postponed task back to its slot today`() {
        val scenario = scenario()
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))
        val postponed = scenario.postpone(call)
        val laterToday =
            scenario.input().copy(now = Now(tuesday, LocalTime(16, 0)), occurrences = postponed.occurrences)

        val back = Replanned(Planner.undoMoves(laterToday, postponed.moves).occurrences).planned(call)

        assertEquals(tuesday, back.date)
        assertEquals(LocalTime(18, 0), back.time)
        assertEquals(0, back.moveCount)
    }

    @Test
    fun `AC-47 undo brings a postponed task back from the waiting list to today`() {
        val scenario = scenario(DayLimit(energy = 8, tasks = 2))
        scenario.fillLaterDays(perDay = 2)
        val photos = scenario.chore("Sort old photos", tuesday)
        val postponed = scenario.postpone(photos)
        val laterToday =
            scenario.input().copy(now = Now(tuesday, LocalTime(16, 0)), occurrences = postponed.occurrences)

        val back = Replanned(Planner.undoMoves(laterToday, postponed.moves).occurrences).only(photos)

        assertEquals(OccurrenceStatus.PLANNED, back.status)
        assertEquals(tuesday, back.date)
    }

    @Test
    fun `AC-47 a postponed task on the waiting list is not put back on today when the planner runs later today`() {
        // Today has room, every later day is full: the postponed task waits and must stay off today.
        val scenario = scenario(DayLimit(energy = 8, tasks = 2))
        scenario.fillLaterDays(perDay = 2)
        val photos = scenario.chore("Sort old photos", tuesday)
        val postponed = scenario.postpone(photos)
        val evening =
            scenario.input().copy(now = Now(tuesday, LocalTime(18, 0)), occurrences = postponed.occurrences)

        val afterReplan = Replanned(Planner.replan(evening).occurrences).only(photos)

        assertEquals(OccurrenceStatus.WAITING, afterReplan.status)
    }

    // ------------------------------------------------------------ pure and deterministic

    @Test
    fun `AC-47 gives the same result for the same plan and time`() {
        val scenario = scenario()
        scenario.anchoredTasks("Wednesday", wednesday, count = 3)
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)
        scenario.chore("Shopping", tuesday, energy = 2)

        assertEquals(scenario.postpone(laundry), scenario.postpone(laundry))
    }
}
