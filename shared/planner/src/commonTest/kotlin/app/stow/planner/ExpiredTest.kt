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
import app.stow.domain.TimeRange
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-14 Expired tasks (AC-5, AC-18a, AC-23). Expected values come from spec 001
 * AC-18a and AC-23, answered question 11 (owner answer to issue #24), and the
 * *Tasks* spec section "Expired tasks" and the Expired row of the status table:
 *
 * - a movable occurrence that is not done when its Done by day has ended,
 *   whether Planned or Waiting, becomes Expired: it leaves the plan and the
 *   waiting list and is never placed again by the planner;
 * - the change is returned as a move with its own target and reason;
 * - the planner returns an *expired* signal for it;
 * - an Anchored occurrence still becomes Missed (AC-13), never Expired.
 *
 * "The Done by day has ended" means the end of that weekday's waking hours,
 * the same day end the planner uses for AC-12 and AC-13 (exactly at the end
 * counts as ended).
 *
 * Expected API (this test's proposal; plan.md does not name it):
 *
 *     enum class OccurrenceStatus { ..., MISSED, EXPIRED }          // shared/domain
 *     sealed interface MoveTarget { ...; data object Expired : MoveTarget }
 *     sealed interface MoveReason { ...; data object DoneByPassed : MoveReason }
 *     enum class SignalKind { ..., EXPIRED }
 *
 * An expiry move is `Move(taskId, <old slot>, MoveTarget.Expired, MoveReason.DoneByPassed, Actor.PLANNER)`.
 * The expired signal of a Planned occurrence carries its old day, which is its
 * Done by day in these tests; the date on a Waiting occurrence's signal, and
 * the date and time an Expired occurrence keeps, are not stated by the spec and
 * not asserted. Times on later days are never asserted.
 *
 * The days: Tuesday 15 to Saturday 19 December 2026. Each day holds 8 energy
 * points and 4 tasks; a "full" day holds 4 Anchored tasks, which can never be
 * moved or moved aside. "Call the bank" (Normal, energy 1, open for the day
 * unless stated) must be done by Friday. Every task here is a one-off.
 */
class ExpiredTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private val eightByFour = DayLimit(energy = 8, tasks = 4)

    private fun at(
        day: LocalDate,
        hour: Int,
        minute: Int = 0,
    ): Now = Now(day, LocalTime(hour, minute))

    private fun scenario(
        now: Now,
        settings: UserSettings = UserSettings.DEFAULT,
    ): PlanScenario = PlanScenario(now, eightByFour, settings)

    private fun PlanScenario.fullOfAnchored(day: LocalDate) {
        anchoredTasks("Anchored on $day", day, count = 4)
    }

    private fun expiryOf(
        id: TaskId,
        from: Slot,
    ): Move = Move(id, from, MoveTarget.Expired, MoveReason.DoneByPassed, Actor.PLANNER)

    private fun PlanResult.signalsOf(id: TaskId): List<Signal> = signals.filter { it.taskId == id }

    /** Call the bank as a movable one-off on [on], done by [doneBy], with auto-move off for this task. */
    private fun PlanScenario.bankWithAutoMoveOff(
        on: LocalDate,
        doneBy: LocalDate,
    ): TaskId {
        val task =
            Task.create(
                id = TaskId("Call the bank"),
                title = "Call the bank",
                date = on,
                type = TaskType.OTHER,
                anchored = false,
                energy = Energy(1),
                doneBy = doneBy,
                repeat = RepeatRule.None,
                autoMoveOff = true,
            )
        return series(task, listOf(Occurrence(task.id, on, null)))
    }

    private fun assertExpiredOnFriday(
        result: PlanResult,
        bank: TaskId,
    ) {
        assertEquals(OccurrenceStatus.EXPIRED, result.after(bank).status)
        assertEquals(listOf(expiryOf(bank, Slot(friday, null))), result.moves.filter { it.taskId == bank })
        assertEquals(listOf(Signal(SignalKind.EXPIRED, bank, friday)), result.signalsOf(bank))
    }

    /** The one occurrence of [id] after this run, whatever its status. */
    private fun PlanResult.after(id: TaskId): Occurrence = Replanned(occurrences).only(id)

    // ------------------------------------------------------------ AC-5 status

    @Test
    fun `AC-5 an occurrence can be Expired`() {
        assertTrue(OccurrenceStatus.entries.any { it.name == "EXPIRED" })
    }

    // ------------------------------------------------------------ Planned on its Done by day

    @Test
    fun `AC-18a a Planned occurrence still undone when its Done by day ends becomes Expired`() {
        // Friday at 22, the end of Friday's waking hours. Call the bank is still on Friday, not done.
        val scenario = scenario(at(friday, 22))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)

        val result = scenario.result()

        assertEquals(OccurrenceStatus.EXPIRED, result.after(bank).status)
    }

    @Test
    fun `AC-18a an Expired occurrence leaves the plan and is not placed on any later day`() {
        // Saturday and every day after it are empty, but they lie after the Done by date.
        val scenario = scenario(at(friday, 22))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)

        val result = scenario.result()

        val bankAfter = Replanned(result.occurrences).all(bank)
        assertTrue(bankAfter.none { it.status == OccurrenceStatus.PLANNED }, "not in the plan: $bankAfter")
        assertTrue(bankAfter.none { it.status == OccurrenceStatus.WAITING }, "not on the waiting list: $bankAfter")
        assertTrue(result.moves.none { it.taskId == bank && it.to is Slot }, "no move to a slot: ${result.moves}")
    }

    @Test
    fun `AC-18a records the expiry as a move with its own target and reason`() {
        val scenario = scenario(at(friday, 22))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)

        val moves = scenario.result().moves.filter { it.taskId == bank }

        assertEquals(listOf(expiryOf(bank, Slot(friday, null))), moves)
    }

    @Test
    fun `AC-18a a fixed-time occurrence still undone when its Done by day ends becomes Expired`() {
        val scenario = scenario(at(friday, 22))
        val bank = scenario.fixedChore("Call the bank", friday, LocalTime(10, 0), doneBy = friday)

        val result = scenario.result()

        assertEquals(OccurrenceStatus.EXPIRED, result.after(bank).status)
        assertEquals(
            listOf(expiryOf(bank, Slot(friday, LocalTime(10, 0)))),
            result.moves.filter { it.taskId == bank },
        )
    }

    @Test
    fun `AC-18a an occurrence is not Expired before its Done by day has ended`() {
        // Friday at 21 59. Friday's waking hours run until 22, so the day has not ended.
        val scenario = scenario(at(friday, 21, 59))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)
        val before = scenario.occurrence(bank)

        val result = scenario.result()

        Replanned(result.occurrences).assertUntouched(before)
        assertTrue(result.moves.isEmpty(), "nothing moves: ${result.moves}")
        assertTrue(result.signals.isEmpty(), "no signals: ${result.signals}")
    }

    @Test
    fun `AC-18a the Done by day ends at the end of that weekday own waking hours`() {
        // Friday's waking hours are 08-20 instead of 08-22. At 20 on Friday the Done by day has ended.
        val earlyFriday =
            WakingHours(
                DayOfWeek.entries.associateWith {
                    val end = if (it == DayOfWeek.FRIDAY) LocalTime(20, 0) else LocalTime(22, 0)
                    TimeRange(LocalTime(8, 0), end)
                },
            )
        val settings = UserSettings.DEFAULT.copy(wakingHours = earlyFriday)
        val scenario = scenario(at(friday, 20), settings)
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)

        assertEquals(OccurrenceStatus.EXPIRED, scenario.result().after(bank).status)
    }

    @Test
    fun `AC-18a a Planned occurrence left on a day before its Done by day expires once the Done by day has passed`() {
        // Call the bank was planned for Tuesday and must be done by Wednesday. The planner
        // did not run in between; now it is Thursday at 09.
        val scenario = scenario(at(thursday, 9))
        val bank = scenario.chore("Call the bank", tuesday, doneBy = wednesday)

        val result = scenario.result()

        assertEquals(OccurrenceStatus.EXPIRED, result.after(bank).status)
        assertEquals(listOf(expiryOf(bank, Slot(tuesday, null))), result.moves.filter { it.taskId == bank })
    }

    @Test
    fun `AC-18a an occurrence put on its Done by day by the AC-18 fallback expires when that day ends undone`() {
        // Tuesday at 22: Wednesday to Friday are full, so Call the bank goes on Friday, its Done by day (AC-18).
        val scenario = scenario(at(tuesday, 22))
        val bank = scenario.chore("Call the bank", tuesday, doneBy = friday)
        listOf(wednesday, thursday, friday).forEach { scenario.fullOfAnchored(it) }
        val tuesdayRun = scenario.result()
        assertEquals(friday, Replanned(tuesdayRun.occurrences).dateOf(bank), "the AC-18 fallback puts it on Friday")

        // Friday at 22: it is still not done.
        val fridayRun =
            Planner.replan(scenario.input().copy(now = at(friday, 22), occurrences = tuesdayRun.occurrences))

        assertEquals(OccurrenceStatus.EXPIRED, fridayRun.after(bank).status)
        assertEquals(listOf(expiryOf(bank, Slot(friday, null))), fridayRun.moves.filter { it.taskId == bank })
    }

    @Test
    fun `AC-18a an occurrence whose Done by day ends today is Expired instead of falling back to today`() {
        // Tuesday at 22 and Call the bank must be done by Tuesday. The AC-18 fallback no longer applies.
        val scenario = scenario(at(tuesday, 22))
        val bank = scenario.chore("Call the bank", tuesday, doneBy = tuesday)

        val result = scenario.result()

        assertEquals(OccurrenceStatus.EXPIRED, result.after(bank).status)
        assertTrue(result.signalsOf(bank).none { it.kind == SignalKind.DONE_BY_AT_RISK }, "${result.signals}")
    }

    @Test
    fun `AC-18a an Expired occurrence does not count in the load of its old day`() {
        // Friday holds 4 Anchored tasks and Call the bank, which expires at the end of Friday.
        // At 22 00 the Anchored tasks are Missed too (AC-13), so compare with the same Friday without the bank call.
        val scenario = scenario(at(friday, 22))
        scenario.chore("Call the bank", friday, doneBy = friday)
        scenario.fullOfAnchored(friday)
        val without = scenario(at(friday, 22))
        without.fullOfAnchored(friday)

        val fridayLoad = scenario.loadAfter(scenario.replan(), friday)
        val expected = without.loadAfter(without.replan(), friday)

        assertEquals(expected, fridayLoad, "the expired bank call adds nothing to Friday")
    }

    // ------------------------------------------------------------ still placed while the Done by day runs

    @Test
    fun `AC-18 and AC-18a an occurrence due today with its Done by day today is placed on today not Expired`() {
        // Wednesday at 09. Call the bank was missed on Tuesday and must be done by Wednesday. Wednesday is empty.
        val scenario = scenario(at(wednesday, 9))
        val bank = scenario.chore("Call the bank", tuesday, doneBy = wednesday)

        val result = scenario.result()

        assertEquals(wednesday, Replanned(result.occurrences).dateOf(bank))
        assertTrue(result.moves.none { it.to == MoveTarget.Expired }, "${result.moves}")
        assertTrue(result.signals.none { it.kind == SignalKind.EXPIRED }, "${result.signals}")
    }

    @Test
    fun `AC-18 and AC-18a an occurrence that fits nowhere with its Done by day today goes on today not Expired`() {
        // Wednesday at 09 and Wednesday is full of Anchored tasks; Thursday onward is after the Done by date.
        val scenario = scenario(at(wednesday, 9))
        val bank = scenario.chore("Call the bank", tuesday, doneBy = wednesday)
        scenario.fullOfAnchored(wednesday)

        val result = scenario.result()

        assertEquals(wednesday, Replanned(result.occurrences).dateOf(bank), "the AC-18 fallback puts it on today")
        assertTrue(result.moves.none { it.to == MoveTarget.Expired }, "${result.moves}")
    }

    @Test
    fun `AC-18a a Planned occurrence whose task has auto-move off still becomes Expired when its Done by day ends`() {
        // AC-18a names no auto-move exception: Not moved (AC-14) only applies while the Done by day runs.
        val scenario = scenario(at(friday, 22))
        val bank = scenario.bankWithAutoMoveOff(friday, doneBy = friday)

        assertExpiredOnFriday(scenario.result(), bank)
    }

    @Test
    fun `AC-18a a Planned occurrence still becomes Expired when the user has auto-move off`() {
        val scenario = scenario(at(friday, 22), UserSettings.DEFAULT.copy(autoMove = false))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)

        assertExpiredOnFriday(scenario.result(), bank)
    }

    @Test
    fun `AC-18a and AC-20 a push meeting an occurrence whose Done by day has ended expires it instead of placing it`() {
        // Friday at 22 and no replan has run since. Call the bank is still Planned on Friday, done by Friday.
        // Saturday onward is empty, but lies after the Done by date.
        val scenario = scenario(at(friday, 22))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)

        val result = Planner.pushRestOfDay(scenario.input(), Actor.USER)

        assertExpiredOnFriday(result, bank)
        val bankAfter = Replanned(result.occurrences).all(bank)
        assertTrue(bankAfter.none { it.date > friday }, "not on any later day: $bankAfter")
        assertTrue(result.moves.none { it.taskId == bank && it.to is Slot }, "no move to a slot: ${result.moves}")
    }

    // ------------------------------------------------------------ Waiting

    @Test
    fun `AC-18a a Waiting occurrence whose Done by day has passed becomes Expired and leaves the waiting list`() {
        // Call the bank has waited since Tuesday at 22 and had to be done by Thursday. Now it is Friday
        // at 09 and Friday onward is empty, so room has appeared, but only after the Done by date.
        val scenario = scenario(at(friday, 9))
        val bank =
            scenario.chore(
                "Call the bank",
                tuesday,
                doneBy = thursday,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(tuesday, LocalTime(22, 0)),
            )

        val result = scenario.result()

        assertEquals(OccurrenceStatus.EXPIRED, result.after(bank).status)
        val bankMoves = result.moves.filter { it.taskId == bank }
        assertEquals(1, bankMoves.size, "one move: $bankMoves")
        assertEquals(MoveTarget.Expired, bankMoves.single().to)
        assertEquals(MoveReason.DoneByPassed, bankMoves.single().reason)
        assertEquals(Actor.PLANNER, bankMoves.single().actor)
    }

    @Test
    fun `AC-18a a Waiting occurrence expires exactly when its Done by day ends`() {
        val scenario = scenario(at(thursday, 22))
        val bank =
            scenario.chore(
                "Call the bank",
                tuesday,
                doneBy = thursday,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(tuesday, LocalTime(22, 0)),
            )

        assertEquals(OccurrenceStatus.EXPIRED, scenario.result().after(bank).status)
    }

    @Test
    fun `AC-17 and AC-18a a Waiting occurrence is still placed on its Done by day when room appears before it ends`() {
        // Thursday at 09, Thursday is empty and the Done by day is Thursday.
        val scenario = scenario(at(thursday, 9))
        val bank =
            scenario.chore(
                "Call the bank",
                tuesday,
                doneBy = thursday,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(tuesday, LocalTime(22, 0)),
            )

        val result = scenario.result()

        assertEquals(thursday, Replanned(result.occurrences).dateOf(bank))
        assertTrue(result.moves.none { it.to == MoveTarget.Expired }, "${result.moves}")
    }

    // ------------------------------------------------------------ never placed again

    @Test
    fun `AC-18a an Expired occurrence is never placed again even when every later day has room`() {
        // Call the bank expired on Wednesday. Now it is Thursday at 09 and every day is empty.
        val scenario = scenario(at(thursday, 9))
        val bank = scenario.chore("Call the bank", wednesday, doneBy = wednesday, status = OccurrenceStatus.EXPIRED)
        val before = scenario.occurrence(bank)

        val result = scenario.result()

        assertEquals(before, Replanned(result.occurrences).only(bank), "it stays exactly as it was")
        assertTrue(result.moves.isEmpty(), "no moves: ${result.moves}")
        assertTrue(result.signals.isEmpty(), "no signals: ${result.signals}")
    }

    @Test
    fun `AC-18a an occurrence that expired stays Expired in every later run`() {
        // Friday at 22 it expires. On Saturday at 09 and Saturday at 22 the planner runs again with room on every day.
        val scenario = scenario(at(friday, 22))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)
        val fridayRun = scenario.result()

        val saturdayMorning =
            Planner.replan(scenario.input().copy(now = at(saturday, 9), occurrences = fridayRun.occurrences))
        val saturdayEvening =
            Planner.replan(scenario.input().copy(now = at(saturday, 22), occurrences = saturdayMorning.occurrences))

        listOf(saturdayMorning, saturdayEvening).forEach { run ->
            assertEquals(OccurrenceStatus.EXPIRED, run.after(bank).status)
            assertTrue(run.moves.none { it.taskId == bank }, "no new move: ${run.moves}")
            assertTrue(run.signalsOf(bank).isEmpty(), "no new signal: ${run.signals}")
        }
    }

    @Test
    fun `AC-18a a push of the rest of today leaves an Expired occurrence where it is`() {
        // Thursday at 15. Call the bank expired on Wednesday; Thursday's Laundry is pushed.
        val scenario = scenario(at(thursday, 15))
        val bank = scenario.chore("Call the bank", wednesday, doneBy = wednesday, status = OccurrenceStatus.EXPIRED)
        scenario.chore("Laundry", thursday)
        val before = scenario.occurrence(bank)

        val result = Planner.pushRestOfDay(scenario.input(), Actor.USER)

        assertEquals(before, Replanned(result.occurrences).only(bank))
        assertTrue(result.moves.none { it.taskId == bank }, "${result.moves}")
    }

    // ------------------------------------------------------------ Anchored

    @Test
    fun `AC-13 and AC-18a an Anchored occurrence with a Done by becomes Missed not Expired`() {
        val scenario = scenario(at(friday, 22))
        val dentist = scenario.anchored("Dentist", friday, doneBy = friday)

        val result = scenario.result()

        val after = Replanned(result.occurrences).only(dentist)
        assertEquals(OccurrenceStatus.MISSED, after.status)
        assertEquals(friday, after.date, "it stays on its day")
        assertTrue(result.moves.none { it.taskId == dentist }, "an Anchored occurrence is never moved: ${result.moves}")
        assertTrue(result.signalsOf(dentist).none { it.kind == SignalKind.EXPIRED }, "${result.signals}")
    }

    @Test
    fun `AC-13 and AC-18a an Anchored occurrence left on a day before its Done by day becomes Missed not Expired`() {
        val scenario = scenario(at(thursday, 9))
        val dentist = scenario.anchored("Dentist", tuesday, doneBy = wednesday)

        val after = Replanned(scenario.result().occurrences).only(dentist)

        assertEquals(OccurrenceStatus.MISSED, after.status)
        assertEquals(tuesday, after.date)
    }

    // ------------------------------------------------------------ done, skipped and cancelled

    @Test
    fun `AC-18a only occurrences not done expire - Done Skipped and Cancelled ones stay as they are`() {
        val scenario = scenario(at(friday, 22))
        val kept =
            listOf(OccurrenceStatus.DONE, OccurrenceStatus.SKIPPED, OccurrenceStatus.CANCELLED).map { status ->
                scenario.occurrence(scenario.chore("Task $status", friday, doneBy = friday, status = status))
            }

        val result = scenario.result()

        kept.forEach { assertEquals(it, Replanned(result.occurrences).only(it.taskId)) }
        assertTrue(result.moves.isEmpty(), "${result.moves}")
        assertTrue(result.signals.isEmpty(), "${result.signals}")
    }

    // ------------------------------------------------------------ AC-23 expired signal

    @Test
    fun `AC-23 signals expired when a Planned occurrence expires`() {
        val scenario = scenario(at(friday, 22))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)

        val result = scenario.result()

        assertEquals(listOf(Signal(SignalKind.EXPIRED, bank, friday)), result.signalsOf(bank))
    }

    @Test
    fun `AC-23 signals expired when a Waiting occurrence expires and gives no other signal for it`() {
        val scenario = scenario(at(friday, 9))
        val bank =
            scenario.chore(
                "Call the bank",
                tuesday,
                doneBy = thursday,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(tuesday, LocalTime(22, 0)),
            )

        val signals = scenario.result().signalsOf(bank)

        assertEquals(listOf(SignalKind.EXPIRED), signals.map { it.kind })
    }

    @Test
    fun `AC-23 gives one expired signal for each occurrence that expires`() {
        val scenario = scenario(at(friday, 22))
        val bank = scenario.chore("Call the bank", friday, doneBy = friday)
        val form = scenario.chore("Send the tax form", thursday, doneBy = friday)

        val expired = scenario.result().signals.filter { it.kind == SignalKind.EXPIRED }

        assertEquals(setOf(bank, form), expired.map { it.taskId }.toSet())
        assertEquals(2, expired.size, "$expired")
    }
}
