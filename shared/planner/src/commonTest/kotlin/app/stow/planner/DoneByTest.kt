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
import kotlin.test.assertTrue

/**
 * T-8 Done by fallback (AC-18). Expected values come from spec 001 AC-18 and
 * the last rule of the *Tasks* spec section "Waiting list": an occurrence with a
 * Done by date that still does not fit after making room (AC-16) goes on its
 * Done by day, even if that day becomes over. It does not go to the waiting list.
 *
 * Expected API (Planner.kt, as in plan.md; Waiting.kt holds the fallback):
 *
 *     fun Planner.replan(input: PlanInput): PlanResult
 *     fun Planner.dayLoad(input: PlanInput, date: LocalDate): DayLoad
 *
 * Only days are asserted, never times (open issues #17, #18, #19), so every
 * task here is open for the day. The "Done by at risk" signal is AC-23 (T-11).
 *
 * The days: Tuesday 15 to Saturday 19 December 2026. It is Tuesday at 22:00, the
 * end of the user's day, so movable tasks left open on Tuesday are re-planned.
 * Each day holds 8 energy points and 4 tasks; a "full" day holds 4 Anchored
 * tasks, which can never be moved or moved aside. "Call the bank" (Normal,
 * energy 1) must be done by Friday.
 */
class DoneByTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))
    private val wednesdayMorning = Now(wednesday, LocalTime(9, 0))

    private fun scenario(): PlanScenario = PlanScenario(endOfTuesday, DayLimit(energy = 8, tasks = 4))

    private fun PlanScenario.fullOfAnchored(day: LocalDate) {
        anchoredTasks("Anchored on $day", day, count = 4)
    }

    private fun PlanScenario.callTheBank() = chore("Call the bank", tuesday, doneBy = friday)

    @Test
    fun `AC-18 puts an occurrence that does not fit by its Done by date on its Done by day`() {
        val scenario = scenario()
        // Wednesday, Thursday and Friday are full. Saturday is empty, but after the Done by date.
        val bank = scenario.callTheBank()
        listOf(wednesday, thursday, friday).forEach { scenario.fullOfAnchored(it) }

        val result = scenario.replan()

        val bankAfter = result.planned(bank)
        assertEquals(friday, bankAfter.date, "it goes on its Done by day, not after it")
        assertEquals(OccurrenceStatus.PLANNED, bankAfter.status)
        val waiting = result.all(bank).filter { it.status == OccurrenceStatus.WAITING }
        assertTrue(waiting.isEmpty(), "it does not go on the waiting list")
    }

    @Test
    fun `AC-18 lets the Done by day become over`() {
        val scenario = scenario()
        scenario.callTheBank()
        listOf(wednesday, thursday, friday).forEach { scenario.fullOfAnchored(it) }

        val fridayLoad = scenario.loadAfter(scenario.replan(), friday)

        assertEquals(LoadLevel.OVER, fridayLoad.level, "Friday holds 5 tasks against a limit of 4")
        assertEquals(5, fridayLoad.count)
    }

    @Test
    fun `AC-18 records the move to the Done by day`() {
        val scenario = scenario()
        val bank = scenario.callTheBank()
        listOf(wednesday, thursday, friday).forEach { scenario.fullOfAnchored(it) }

        val moves = scenario.result().moves.filter { it.taskId == bank }

        assertEquals(1, moves.size, "one move: $moves")
        assertEquals(Slot(tuesday, null), moves.single().from)
        assertEquals(Slot(friday, null), moves.single().to)
    }

    @Test
    fun `AC-18 makes room before putting an occurrence on an over Done by day`() {
        val scenario = scenario()
        // Thursday holds 3 Anchored tasks and Sort old photos (Low), which can be moved aside.
        val bank = scenario.callTheBank()
        scenario.fullOfAnchored(wednesday)
        scenario.anchoredTasks("Thursday anchored", thursday, count = 3)
        val photos = scenario.chore("Sort old photos", thursday, priority = Priority.LOW)
        scenario.fullOfAnchored(friday)

        val result = scenario.replan()

        assertEquals(thursday, result.dateOf(bank), "room is made on Thursday first")
        assertEquals(saturday, result.dateOf(photos), "the Low task is placed again in the nearest slot that fits")
        assertEquals(LoadLevel.FULL, scenario.loadAfter(result, friday).level, "Friday is not made over")
    }

    @Test
    fun `AC-18 does not move same-priority tasks aside when it falls back to the Done by day`() {
        val scenario = scenario()
        // Wednesday to Friday each hold 3 Anchored tasks and one Normal task,
        // which cannot be moved aside for a Normal task.
        val bank = scenario.callTheBank()
        val others =
            listOf(wednesday, thursday, friday).map { day ->
                scenario.anchoredTasks("Anchored on $day", day, count = 3)
                scenario.occurrence(scenario.chore("Laundry on $day", day))
            }

        val result = scenario.replan()

        assertEquals(friday, result.dateOf(bank))
        others.forEach { result.assertUntouched(it) }
    }

    @Test
    fun `AC-18 never moves an Anchored task to fit an occurrence on its Done by day`() {
        val scenario = scenario()
        val bank = scenario.callTheBank()
        listOf(wednesday, thursday, friday).forEach { scenario.fullOfAnchored(it) }
        val anchoredOnFriday = scenario.input().occurrences.filter { it.date == friday }

        val result = scenario.replan()

        assertEquals(friday, result.dateOf(bank))
        anchoredOnFriday.forEach { result.assertUntouched(it) }
    }

    // ------------------------------------------------------------ Done by today or passed

    /**
     * Wednesday 16 December at 09:00, so Wednesday's waking hours (08:00-22:00)
     * are still running. "Call the bank" (Normal, energy 1) was planned for
     * Tuesday, was missed, and is re-planned now. Wednesday holds 4 Anchored
     * tasks, so it is full and nothing on it can be moved aside (AC-16: never
     * Anchored tasks, never occurrences on today). Every day after Wednesday is
     * empty but lies after the Done by date, so no slot fits (AC-9).
     */
    private fun missedBankDoneBy(doneBy: LocalDate): Pair<PlanScenario, TaskId> {
        val scenario = PlanScenario(wednesdayMorning, DayLimit(energy = 8, tasks = 4))
        val bank = scenario.chore("Call the bank", tuesday, doneBy = doneBy)
        scenario.fullOfAnchored(wednesday)
        return scenario to bank
    }

    @Test
    fun `AC-18 puts a missed occurrence on today when today is its Done by day and nothing fits`() {
        val (scenario, bank) = missedBankDoneBy(doneBy = wednesday)

        val result = scenario.replan()

        val bankAfter = result.planned(bank)
        assertEquals(wednesday, bankAfter.date, "it goes on its Done by day, today")
        assertEquals(OccurrenceStatus.PLANNED, bankAfter.status)
        assertTrue(
            result.all(bank).none { it.status == OccurrenceStatus.WAITING },
            "it does not go on the waiting list",
        )
    }

    @Test
    fun `AC-18 lets today become over when today is the Done by day`() {
        val (scenario, _) = missedBankDoneBy(doneBy = wednesday)

        val wednesdayLoad = scenario.loadAfter(scenario.replan(), wednesday)

        assertEquals(LoadLevel.OVER, wednesdayLoad.level, "Wednesday holds 5 tasks against a limit of 4")
        assertEquals(5, wednesdayLoad.count)
    }

    @Test
    fun `AC-18 records the move to today when today is the Done by day`() {
        val (scenario, bank) = missedBankDoneBy(doneBy = wednesday)

        val moves = scenario.result().moves.filter { it.taskId == bank }

        assertEquals(
            listOf(Move(bank, Slot(tuesday, null), Slot(wednesday, null), MoveReason.Automatic, Actor.PLANNER)),
            moves,
        )
    }

    // The spec does not say what happens when the Done by day has already passed:
    // AC-18's "its Done by day" would be a day in the past. Issue #24 asks the
    // owner. Until it is answered, the occurrence is never put on a past day and
    // goes to the waiting list like any occurrence with no fitting slot (AC-17).
    @Test
    fun `AC-17 and AC-18 put an occurrence whose Done by day has passed on the waiting list`() {
        val (scenario, bank) = missedBankDoneBy(doneBy = tuesday)

        val result = scenario.replan()

        val bankAfter = result.only(bank)
        assertEquals(OccurrenceStatus.WAITING, bankAfter.status, "no slot fits and the Done by day has passed")
        assertEquals(LocalDateTime(wednesday, LocalTime(9, 0)), bankAfter.waitingSince, "it waits from now")
    }

    @Test
    fun `AC-17 and AC-18 never put an occurrence on a past day when its Done by day has passed`() {
        val (scenario, bank) = missedBankDoneBy(doneBy = tuesday)

        val result = scenario.replan()

        assertTrue(
            result.all(bank).none { it.status == OccurrenceStatus.PLANNED && it.date < wednesday },
            "it is not planned on Tuesday or any other past day: ${result.all(bank)}",
        )
        val toPastDays = scenario.result().moves.filter { it.taskId == bank && it.to is Slot }
        assertTrue(toPastDays.none { (it.to as Slot).date < wednesday }, "no move to a past day: $toPastDays")
    }
}
