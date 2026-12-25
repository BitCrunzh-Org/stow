package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskId
import app.stow.domain.UserSettings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-11 signals (AC-23). Expected values come from spec 001 AC-23, the *Tasks*
 * spec sections "Waiting list" and "Moved many times" (decided question 8:
 * "asks after 3 moves, once per task") and the *Helpers* spec "Alerts to the
 * helper" table. The planner only returns signals; a later slice turns them
 * into alerts and notes.
 *
 * - *entered waiting list*: an occurrence goes to the waiting list;
 * - *Done by at risk*: an occurrence could not be placed before its Done by
 *   date and was put on its Done by day (AC-18);
 * - *keeps sliding*: an occurrence reaches 3 moves, once per task.
 *
 * Expected API (Signals.kt / Planner.kt; plan.md gives `Signal` and
 * `PlanResult.signals`, the rest is this test's proposal):
 *
 *     enum class SignalKind { ENTERED_WAITING_LIST, DONE_BY_AT_RISK, KEEPS_SLIDING }
 *     data class Signal(val kind: SignalKind, val taskId: TaskId, val date: LocalDate)
 *     data class PlanResult(..., val signals: List<Signal>)
 *     data class PlanInput(..., val keepsSlidingAsked: Set<TaskId> = emptySet())
 *
 * The planner is pure and keeps no memory between runs, so "once per task" is
 * known from the input: [PlanInput.keepsSlidingAsked] holds the tasks the
 * keeps-sliding question was already raised for; the caller stores it.
 * The threshold is [UserSettings.askAfterMoves] (3 by default).
 *
 * Only the Done by at risk signal's date is asserted (the Done by day, where
 * the occurrence now is). What date the other two signals carry is not stated
 * by the spec and is not asserted. Times on later days are never asserted
 * (open issues #17, #18, #19).
 *
 * The days: Tuesday 15 December 2026 onward. Each day holds 8 energy points and
 * 4 tasks; a "full" day holds 4 Anchored tasks, which can never be moved or
 * moved aside. Cancel near next repeat is off, and every task here is a one-off.
 */
class SignalsTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)

    /** Past the last day of the 14-day look-ahead from Tuesday 15 December. */
    private val pastLookAhead = LocalDate(2026, 12, 31)

    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))
    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))

    private val noRepeatCancel = UserSettings.DEFAULT.copy(cancelNearNextRepeatDays = null)

    private val eightByFour = DayLimit(energy = 8, tasks = 4)

    private fun scenario(now: Now = endOfTuesday): PlanScenario = PlanScenario(now, eightByFour, noRepeatCancel)

    /** Every day from [from] to [to], both included, holds 4 Anchored tasks. */
    private fun PlanScenario.fullFrom(
        from: LocalDate,
        to: LocalDate = pastLookAhead,
    ) {
        generateSequence(from) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= to }
            .forEach { anchoredTasks("Anchored on $it", it, count = 4) }
    }

    private fun PlanResult.signalsOf(
        kind: SignalKind,
        id: TaskId,
    ): List<Signal> = signals.filter { it.kind == kind && it.taskId == id }

    // ------------------------------------------------------------ entered waiting list

    @Test
    fun `AC-23 signals entered waiting list when an occurrence goes to the waiting list`() {
        val scenario = scenario()
        // Tuesday 22:00: Sort old photos is left undone, and every day in the look-ahead is full.
        val photos = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        scenario.fullFrom(wednesday)

        val result = scenario.result()

        assertEquals(OccurrenceStatus.WAITING, Replanned(result.occurrences).only(photos).status)
        assertEquals(1, result.signalsOf(SignalKind.ENTERED_WAITING_LIST, photos).size)
    }

    @Test
    fun `AC-23 gives no entered waiting list signal for an occurrence already waiting`() {
        val scenario = scenario()
        // Sort old photos has waited since Monday evening, and there is still no room.
        val photos =
            scenario.chore(
                "Sort old photos",
                monday,
                priority = Priority.LOW,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(monday, LocalTime(22, 0)),
            )
        scenario.fullFrom(wednesday)

        val result = scenario.result()

        assertEquals(OccurrenceStatus.WAITING, Replanned(result.occurrences).only(photos).status)
        assertTrue(result.signalsOf(SignalKind.ENTERED_WAITING_LIST, photos).isEmpty(), "it did not newly enter")
    }

    @Test
    fun `AC-23 signals entered waiting list when a push finds no slot`() {
        val scenario = scenario(tuesdayAfternoon)
        // Tuesday 15:00: the user pushes the rest of the day; every later day is full.
        val photos = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        scenario.fullFrom(wednesday)

        val result = Planner.pushRestOfDay(scenario.input(), Actor.USER)

        assertEquals(OccurrenceStatus.WAITING, Replanned(result.occurrences).only(photos).status)
        assertEquals(1, result.signalsOf(SignalKind.ENTERED_WAITING_LIST, photos).size)
    }

    // ------------------------------------------------------------ Done by at risk

    @Test
    fun `AC-23 signals Done by at risk when an occurrence is put on its Done by day`() {
        val scenario = scenario()
        // Call the bank must be done by Friday. Wednesday, Thursday and Friday are full.
        val bank = scenario.chore("Call the bank", tuesday, doneBy = friday)
        scenario.fullFrom(wednesday, friday)

        val result = scenario.result()

        assertEquals(friday, Replanned(result.occurrences).dateOf(bank), "AC-18 puts it on its Done by day")
        val atRisk = result.signalsOf(SignalKind.DONE_BY_AT_RISK, bank)
        assertEquals(listOf(Signal(SignalKind.DONE_BY_AT_RISK, bank, friday)), atRisk)
    }

    @Test
    fun `AC-23 gives no entered waiting list signal when a Done by occurrence goes on its Done by day`() {
        val scenario = scenario()
        val bank = scenario.chore("Call the bank", tuesday, doneBy = friday)
        scenario.fullFrom(wednesday, friday)

        val result = scenario.result()

        assertTrue(result.signalsOf(SignalKind.ENTERED_WAITING_LIST, bank).isEmpty(), "it never waited")
    }

    @Test
    fun `AC-23 gives no Done by at risk signal when the occurrence fits before its Done by date`() {
        val scenario = scenario()
        // Wednesday is full, Thursday is empty, Done by is Friday.
        val bank = scenario.chore("Call the bank", tuesday, doneBy = friday)
        scenario.fullFrom(wednesday, wednesday)

        val result = scenario.result()

        assertEquals(thursday, Replanned(result.occurrences).dateOf(bank))
        assertTrue(result.signalsOf(SignalKind.DONE_BY_AT_RISK, bank).isEmpty())
    }

    // ------------------------------------------------------------ keeps sliding

    @Test
    fun `AC-23 signals keeps sliding when an occurrence reaches 3 moves`() {
        val scenario = scenario()
        // Vacuuming already slid twice; Tuesday ends undone and Wednesday has room: its third move.
        val vacuum = scenario.chore("Vacuum", tuesday, moveCount = 2)

        val result = scenario.result()

        val after = Replanned(result.occurrences).planned(vacuum)
        assertEquals(wednesday, after.date)
        assertEquals(3, after.moveCount)
        assertEquals(1, result.signalsOf(SignalKind.KEEPS_SLIDING, vacuum).size)
    }

    @Test
    fun `AC-23 gives no keeps sliding signal before the third move`() {
        val scenario = scenario()
        // Vacuuming slid once before; this is its second move.
        val vacuum = scenario.chore("Vacuum", tuesday, moveCount = 1)

        val result = scenario.result()

        assertEquals(2, Replanned(result.occurrences).planned(vacuum).moveCount)
        assertTrue(result.signalsOf(SignalKind.KEEPS_SLIDING, vacuum).isEmpty())
    }

    @Test
    fun `AC-23 signals keeps sliding only once per task`() {
        val scenario = scenario()
        // The question was already raised for vacuuming in an earlier run.
        val vacuum = scenario.chore("Vacuum", tuesday, moveCount = 2)

        val result = Planner.replan(scenario.input().copy(keepsSlidingAsked = setOf(vacuum)))

        assertEquals(3, Replanned(result.occurrences).planned(vacuum).moveCount, "it still moves")
        assertTrue(result.signalsOf(SignalKind.KEEPS_SLIDING, vacuum).isEmpty(), "it was already asked")
    }

    @Test
    fun `AC-23 still signals keeps sliding for a task not yet asked when another task was`() {
        val scenario = scenario()
        val vacuum = scenario.chore("Vacuum", tuesday, moveCount = 2)
        val laundry = scenario.chore("Laundry", tuesday, moveCount = 2)

        val result = Planner.replan(scenario.input().copy(keepsSlidingAsked = setOf(laundry)))

        assertEquals(1, result.signalsOf(SignalKind.KEEPS_SLIDING, vacuum).size)
        assertTrue(result.signalsOf(SignalKind.KEEPS_SLIDING, laundry).isEmpty())
    }

    @Test
    fun `AC-23 signals keeps sliding when a push gives an occurrence its third move`() {
        val scenario = scenario(tuesdayAfternoon)
        val vacuum = scenario.chore("Vacuum", tuesday, moveCount = 2)

        val result = Planner.pushRestOfDay(scenario.input(), Actor.USER)

        assertEquals(3, Replanned(result.occurrences).planned(vacuum).moveCount)
        assertEquals(1, result.signalsOf(SignalKind.KEEPS_SLIDING, vacuum).size)
    }

    // ------------------------------------------------------------ no signals

    @Test
    fun `AC-23 gives no signals when nothing is due`() {
        val scenario = scenario(tuesdayAfternoon)
        scenario.chore("Vacuum", tuesday, moveCount = 2)
        scenario.chore("Call the bank", wednesday, doneBy = friday)

        assertTrue(scenario.result().signals.isEmpty())
    }

    @Test
    fun `AC-23 gives no signals for a Missed Anchored occurrence that stays on its day`() {
        val scenario = scenario()
        val dentist = scenario.anchored("Dentist", tuesday)

        val result = scenario.result()

        val after = Replanned(result.occurrences).only(dentist)
        assertEquals(OccurrenceStatus.MISSED, after.status)
        assertEquals(tuesday, after.date)
        assertTrue(result.signals.isEmpty())
    }
}
