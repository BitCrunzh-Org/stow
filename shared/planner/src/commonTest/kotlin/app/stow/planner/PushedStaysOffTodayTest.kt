package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskId
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue #60: a task pushed off today stays off today. Expected values come
 * from spec 001 AC-20 and the *Tasks* spec "Push the rest of the day":
 * on confirm, every Planned task left today that can move "is placed by the
 * re-planning rules above, starting tomorrow". A push that finds no room in
 * the look-ahead sends the task to the waiting list (AC-17), and waiting
 * tasks are tried again every time the planner runs (AC-17). That retry is
 * still the placing of a task the user pushed off today, so it may not put
 * the task back on today: not by the re-plan the server runs right after the
 * push (server AC-17), and not by any later re-plan the same day. This matches
 * the owner's answer to #39 for a task taken off today because its time
 * passed (AC-10): never placed later the same day, only on later days. From
 * tomorrow on it is placed as soon as room appears, like any waiting task.
 * Anchored tasks stay where they are throughout (AC-13, AC-20).
 *
 * The planner keeps no memory between runs, so the only thing a later
 * [Planner.replan] gets is the occurrences [Planner.pushRestOfDay] returned
 * (as the server stores them), with a later "now". These tests feed exactly
 * that back in.
 *
 * The days: Tuesday 15 December 2026 onward. It is Tuesday at 15:00 and
 * today has no busy time. Each day holds 8 energy points and 1 task unless a
 * test says otherwise. From Thursday to well past the 14-day look-ahead every
 * day is already full of Anchored tasks, so the only free later day is
 * Wednesday.
 */
class PushedStaysOffTodayTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val pastLookAhead = tuesday.plus(16, DateTimeUnit.DAY)

    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))
    private val tuesdayEvening = Now(tuesday, LocalTime(18, 0))
    private val oneTaskADay = DayLimit(energy = 8, tasks = 1)

    /** [perDay] Anchored tasks on every day from [from] to past the look-ahead, so those days are full. */
    private fun PlanScenario.fullFrom(
        from: LocalDate,
        perDay: Int = 1,
    ) {
        var day = from
        while (day <= pastLookAhead) {
            anchoredTasks("Anchored on $day", day, count = perDay)
            day = day.plus(1, DateTimeUnit.DAY)
        }
    }

    /**
     * The scenario of issue #60: Tuesday holds Laundry (Normal) and Sort old
     * photos (Low), both movable and open for the day. Wednesday is free and
     * Thursday on is full. The push puts Laundry on Wednesday (Normal goes
     * first, AC-15) and Sort old photos on the waiting list, which leaves
     * Tuesday empty with room to spare.
     */
    private class PushedToWaiting(
        val scenario: PlanScenario,
        val laundry: TaskId,
        val photos: TaskId,
        val pushed: PlanResult,
    )

    private fun pushedToWaiting(): PushedToWaiting {
        val scenario = PlanScenario(tuesdayAfternoon, oneTaskADay)
        val laundry = scenario.chore("Laundry", tuesday, priority = Priority.NORMAL)
        val photos = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        scenario.fullFrom(thursday)
        val pushed = Planner.pushRestOfDay(scenario.input(), Actor.USER)
        val after = Replanned(pushed.occurrences)
        assertEquals(wednesday, after.dateOf(laundry), "precondition: the push puts Laundry on Wednesday")
        assertEquals(
            OccurrenceStatus.WAITING,
            after.only(photos).status,
            "precondition: the push sends Sort old photos to the waiting list",
        )
        return PushedToWaiting(scenario, laundry, photos, pushed)
    }

    /** [Planner.replan] at [now] on the occurrences [pushed] left, optionally with new [limits]. */
    private fun PlanScenario.replanAfter(
        pushed: PlanResult,
        now: Now,
        limits: DayLimits? = null,
    ): PlanResult {
        val base = input()
        return Planner.replan(base.copy(now = now, occurrences = pushed.occurrences, limits = limits ?: base.limits))
    }

    private fun assertNotOnToday(
        id: TaskId,
        result: PlanResult,
    ) {
        val onToday =
            result.occurrences.filter {
                it.taskId == id && it.date == tuesday && it.status == OccurrenceStatus.PLANNED
            }
        assertEquals(emptyList<Occurrence>(), onToday, "${id.value} was pushed off today and must not be back on it")
        val movesOntoToday = result.moves.filter { it.taskId == id && (it.to as? Slot)?.date == tuesday }
        assertEquals(emptyList(), movesOntoToday, "no move puts ${id.value} back on today")
    }

    @Test
    fun `AC-20 a task pushed to the waiting list is not put back on today by the re-plan right after the push`() {
        val day = pushedToWaiting()

        val result = day.scenario.replanAfter(day.pushed, tuesdayAfternoon)

        assertNotOnToday(day.photos, result)
        assertEquals(OccurrenceStatus.WAITING, Replanned(result.occurrences).only(day.photos).status)
    }

    @Test
    fun `AC-20 a task the push sent to the waiting list is not put on today by a re-plan later the same day`() {
        val day = pushedToWaiting()

        val result = day.scenario.replanAfter(day.pushed, tuesdayEvening)

        assertNotOnToday(day.photos, result)
        assertEquals(OccurrenceStatus.WAITING, Replanned(result.occurrences).only(day.photos).status)
    }

    @Test
    fun `AC-20 a pushed waiting task stays off today through repeated re-plans the same day`() {
        val day = pushedToWaiting()

        val first = day.scenario.replanAfter(day.pushed, tuesdayAfternoon)
        val second = day.scenario.replanAfter(first, Now(tuesday, LocalTime(16, 30)))
        val third = day.scenario.replanAfter(second, tuesdayEvening)

        listOf(first, second, third).forEach { assertNotOnToday(day.photos, it) }
    }

    @Test
    fun `AC-17 a pushed waiting task is placed from tomorrow on when room appears later the same day`() {
        // At 18:00 the user raises every day to 2 tasks: Tuesday and Wednesday now both have room.
        val day = pushedToWaiting()
        val twoTasksADay = DayLimits.everyDay(DayLimit(energy = 8, tasks = 2))

        val result = day.scenario.replanAfter(day.pushed, tuesdayEvening, limits = twoTasksADay)

        assertNotOnToday(day.photos, result)
        val after = Replanned(result.occurrences)
        assertEquals(wednesday, after.dateOf(day.photos), "the nearest day from tomorrow with room is Wednesday")
        assertEquals(wednesday, after.dateOf(day.laundry), "Laundry stays on Wednesday")
    }

    @Test
    fun `AC-20 a pushed fixed-time task on the waiting list is not put back later today`() {
        // Call mum at 18:00 is the only task today; every later day is full, so the push makes it wait.
        val scenario = PlanScenario(tuesdayAfternoon, oneTaskADay)
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))
        scenario.fullFrom(wednesday)
        val pushed = Planner.pushRestOfDay(scenario.input(), Actor.USER)
        assertEquals(
            OccurrenceStatus.WAITING,
            Replanned(pushed.occurrences).only(call).status,
            "precondition: the push sends Call mum to the waiting list",
        )

        val rightAfter = scenario.replanAfter(pushed, tuesdayAfternoon)
        val later = scenario.replanAfter(rightAfter, Now(tuesday, LocalTime(16, 0)))

        assertNotOnToday(call, rightAfter)
        assertNotOnToday(call, later)
    }

    @Test
    fun `AC-13 the Anchored task left today stays on its day while the pushed task stays off today`() {
        // Each day holds 2 tasks. Tuesday: Anchored evening medicine, Laundry and Sort old photos.
        // Wednesday already holds 1 Anchored task, so it takes Laundry only; Thursday on is full.
        val scenario = PlanScenario(tuesdayAfternoon, DayLimit(energy = 8, tasks = 2))
        val medicine = scenario.anchored("Medicine", tuesday)
        val laundry = scenario.chore("Laundry", tuesday, priority = Priority.NORMAL)
        val photos = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        scenario.anchored("Wednesday class", wednesday)
        scenario.fullFrom(thursday, perDay = 2)
        val medicineBefore = scenario.occurrence(medicine)
        val pushed = Planner.pushRestOfDay(scenario.input(), Actor.USER)
        val afterPush = Replanned(pushed.occurrences)
        assertEquals(wednesday, afterPush.dateOf(laundry), "precondition: Laundry goes to Wednesday")
        assertEquals(OccurrenceStatus.WAITING, afterPush.only(photos).status, "precondition: Sort old photos waits")

        val result = scenario.replanAfter(pushed, tuesdayAfternoon)

        assertNotOnToday(photos, result)
        Replanned(result.occurrences).assertUntouched(medicineBefore)
        assertTrue(result.moves.none { it.taskId == medicine }, "the Anchored medicine is never moved")
    }
}
