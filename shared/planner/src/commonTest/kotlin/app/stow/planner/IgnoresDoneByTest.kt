package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.UserSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-7a "re-plan an expired task by hand, only this time" (spec 002 AC-15,
 * owner answer to #57), as the planner sees it: the re-planned occurrence
 * carries `ignoresDoneBy = true` and is planned as if its task had no Done by
 * date (spec 001 AC-9, AC-15, AC-16, AC-18, AC-18a). The task and its other
 * occurrences keep the Done by date. Anchored behaviour (AC-13) is unchanged.
 *
 * The days: Tuesday 15 to Saturday 19 December 2026. Each day holds 8 energy
 * points and 4 tasks; a "full" day holds 4 Anchored tasks, which can never be
 * moved or moved aside. Waking hours are 08-22 every day.
 */
class IgnoresDoneByTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private val eightByFour = DayLimit(energy = 8, tasks = 4)

    private fun at(
        day: LocalDate,
        hour: Int,
    ): Now = Now(day, LocalTime(hour, 0))

    private fun scenario(
        now: Now,
        settings: UserSettings = UserSettings.DEFAULT,
    ): PlanScenario = PlanScenario(now, eightByFour, settings)

    private fun PlanScenario.fullOfAnchored(day: LocalDate) {
        anchoredTasks("Anchored on $day", day, count = 4)
    }

    private fun bankTask(
        name: String = "Call the bank",
        doneBy: LocalDate?,
        anchored: Boolean = false,
        priority: Priority = Priority.NORMAL,
    ): Task =
        Task.create(
            id = TaskId(name),
            title = name,
            date = tuesday,
            type = TaskType.OTHER,
            anchored = anchored,
            priority = priority,
            energy = Energy(1),
            doneBy = doneBy,
            repeat = RepeatRule.None,
        )

    /** A task whose one occurrence on [on] was re-planned by hand "only this time". */
    private fun PlanScenario.replannedOnlyThisTime(
        name: String = "Call the bank",
        on: LocalDate,
        doneBy: LocalDate?,
        anchored: Boolean = false,
    ): TaskId {
        val task = bankTask(name, doneBy, anchored)
        return series(task, listOf(Occurrence(task.id, on, null, ignoresDoneBy = true)))
    }

    private fun PlanResult.withStatus(
        id: TaskId,
        status: OccurrenceStatus,
    ): List<Occurrence> = occurrences.filter { it.taskId == id && it.status == status }

    // ------------------------------------------------------------ AC-18a: never expires again

    @Test
    fun `AC-15 only this time the re-planned occurrence is not Expired while another of the task is`() {
        // Thursday at 09. Call the bank must be done by Wednesday. One occurrence was left on Tuesday;
        // the other was re-planned by hand onto Wednesday "only this time" and was not done either.
        val scenario = scenario(at(thursday, 9))
        val task = bankTask(doneBy = wednesday)
        val bank =
            scenario.series(
                task,
                listOf(
                    Occurrence(task.id, tuesday, null),
                    Occurrence(task.id, wednesday, null, ignoresDoneBy = true),
                ),
            )

        val result = scenario.result()

        val expired = result.withStatus(bank, OccurrenceStatus.EXPIRED)
        assertEquals(1, expired.size, "exactly one occurrence expires: ${result.occurrences}")
        assertEquals(false, expired.single().ignoresDoneBy, "the one that keeps the Done by date expires")
        val planned = result.withStatus(bank, OccurrenceStatus.PLANNED).single()
        assertTrue(planned.ignoresDoneBy, "the re-planned one is still planned and keeps its mark: $planned")
        assertTrue(planned.date >= thursday, "placed on today or later: $planned")
        assertEquals(
            listOf(Move(bank, Slot(tuesday, null), MoveTarget.Expired, MoveReason.DoneByPassed, Actor.PLANNER)),
            result.moves.filter { it.taskId == bank && it.to == MoveTarget.Expired },
        )
        assertEquals(1, result.signals.count { it.taskId == bank && it.kind == SignalKind.EXPIRED })
    }

    @Test
    fun `AC-15 only this time an occurrence past its Done by day is untouched while its own day runs`() {
        // Thursday at 09, Done by was Tuesday; the occurrence sits on Thursday and Thursday has not ended.
        val scenario = scenario(at(thursday, 9))
        val bank = scenario.replannedOnlyThisTime(on = thursday, doneBy = tuesday)
        val before = scenario.occurrence(bank)

        val result = scenario.result()

        Replanned(result.occurrences).assertUntouched(before)
        assertTrue(result.moves.isEmpty(), "nothing moves: ${result.moves}")
        assertTrue(result.signals.isEmpty(), "no signals: ${result.signals}")
    }

    // ------------------------------------------------------------ AC-9: slots after Done by fit

    @Test
    fun `AC-15 only this time the re-planned occurrence is placed on a day after its Done by date`() {
        // Friday at 22: the day ends with Call the bank undone. Its Done by date was Wednesday.
        // Saturday is empty.
        val scenario = scenario(at(friday, 22))
        val bank = scenario.replannedOnlyThisTime(on = friday, doneBy = wednesday)

        val result = scenario.result()

        assertEquals(saturday, Replanned(result.occurrences).dateOf(bank))
        assertTrue(result.moves.none { it.to == MoveTarget.Expired }, "${result.moves}")
        assertTrue(result.signals.none { it.kind == SignalKind.EXPIRED }, "${result.signals}")
    }

    // ------------------------------------------------------------ AC-17 / AC-18: waiting list, no fallback

    @Test
    fun `AC-15 only this time with no room the re-planned occurrence goes to the waiting list not its Done by day`() {
        // Tuesday at 22. Call the bank (Done by Friday, but re-planned only this time) is left on Tuesday.
        // The look-ahead is 3 days and Wednesday to Saturday are full of Anchored tasks.
        // A task that keeps its Done by date would go on Friday anyway (AC-18); this one waits.
        val settings = UserSettings.DEFAULT.copy(lookAheadDays = 3)
        val scenario = scenario(at(tuesday, 22), settings)
        val bank = scenario.replannedOnlyThisTime(on = tuesday, doneBy = friday)
        listOf(wednesday, thursday, friday, saturday).forEach { scenario.fullOfAnchored(it) }

        val result = scenario.result()

        val waiting = result.withStatus(bank, OccurrenceStatus.WAITING)
        assertEquals(1, waiting.size, "on the waiting list: ${result.occurrences}")
        assertTrue(result.withStatus(bank, OccurrenceStatus.PLANNED).isEmpty(), "not on Friday: ${result.occurrences}")
        assertTrue(result.signals.none { it.kind == SignalKind.DONE_BY_AT_RISK }, "${result.signals}")
    }

    // ------------------------------------------------------------ AC-16: no Done-by reason to make room

    @Test
    fun `AC-15 only this time the re-planned occurrence does not move others aside to meet the Done by date`() {
        // Tuesday at 22. Call the bank (Normal, Done by Thursday, re-planned only this time) is left on Tuesday.
        // Wednesday and Thursday each hold 3 Anchored tasks and one Low task, so they are full; Friday is empty.
        // A task that keeps its Done by date would move a Low task aside (AC-16); this one goes to Friday.
        val scenario = scenario(at(tuesday, 22))
        val bank = scenario.replannedOnlyThisTime(on = tuesday, doneBy = thursday)
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        scenario.anchoredTasks("Thursday anchored", thursday, count = 3)
        val wednesdayLow = scenario.chore("Water plants", wednesday, priority = Priority.LOW)
        val thursdayLow = scenario.chore("Sort mail", thursday, priority = Priority.LOW)
        val lowBefore = listOf(scenario.occurrence(wednesdayLow), scenario.occurrence(thursdayLow))

        val replanned = scenario.replan()

        assertEquals(friday, replanned.dateOf(bank))
        lowBefore.forEach { replanned.assertUntouched(it) }
    }

    // ------------------------------------------------------------ AC-15 order: counts as no Done by

    @Test
    fun `AC-15 only this time the re-planned occurrence is ordered as one without a Done by date`() {
        // Tuesday at 22. Wednesday has room for one more task; Thursday is empty.
        // Laundry has no Done by date and was planned first; Call the bank has Done by Saturday
        // but ignores it, so the two are equal and planned order decides.
        val scenario = scenario(at(tuesday, 22))
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val laundry = scenario.chore("Laundry", tuesday)
        val bank = scenario.replannedOnlyThisTime(on = tuesday, doneBy = saturday)

        val replanned = scenario.replan()

        assertEquals(wednesday, replanned.dateOf(laundry), "Laundry goes first, on Wednesday")
        assertEquals(thursday, replanned.dateOf(bank), "Call the bank goes second, on Thursday")
    }

    @Test
    fun `AC-15 an occurrence that keeps its Done by date is still ordered before one without`() {
        // Same as above, but Call the bank keeps its Done by date: it goes first.
        val scenario = scenario(at(tuesday, 22))
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val laundry = scenario.chore("Laundry", tuesday)
        val bank = scenario.chore("Call the bank", tuesday, doneBy = saturday)

        val replanned = scenario.replan()

        assertEquals(wednesday, replanned.dateOf(bank), "Call the bank goes first, on Wednesday")
        assertEquals(thursday, replanned.dateOf(laundry), "Laundry goes second, on Thursday")
    }

    // ------------------------------------------------------------ AC-13: Anchored unchanged

    @Test
    fun `AC-13 an Anchored occurrence marked only this time still becomes Missed on its day and never moves`() {
        // Friday at 22. An Anchored task (Done by Wednesday) re-planned only this time onto Friday is not done.
        val scenario = scenario(at(friday, 22))
        val visit = scenario.replannedOnlyThisTime(name = "Doctor", on = friday, doneBy = wednesday, anchored = true)

        val result = scenario.result()

        val after = Replanned(result.occurrences).only(visit)
        assertEquals(OccurrenceStatus.MISSED, after.status)
        assertEquals(friday, after.date)
        assertEquals(emptyList(), result.moves.filter { it.taskId == visit }, "no move for an Anchored task")
    }

    @Test
    fun `AC-13 an Anchored occurrence marked only this time on a later day is left untouched`() {
        val scenario = scenario(at(friday, 22))
        val visit = scenario.replannedOnlyThisTime(name = "Doctor", on = saturday, doneBy = wednesday, anchored = true)
        val before = scenario.occurrence(visit)

        val result = scenario.result()

        Replanned(result.occurrences).assertUntouched(before)
        assertEquals(emptyList(), result.moves.filter { it.taskId == visit })
    }
}
