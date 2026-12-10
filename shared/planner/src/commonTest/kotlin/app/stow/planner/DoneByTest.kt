package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import kotlinx.datetime.LocalDate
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
}
