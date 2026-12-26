package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceOverrides
import app.stow.domain.PreferredTime
import app.stow.domain.RemindBefore
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 004 T-1 (spec 004 AC-1: the reminder fields are "kept when the
 * planner moves the task (a moved fixed-time task keeps its offset; an open
 * task's own reminder keeps its clock time on the new day)").
 *
 * The reminder fields live on the task ("Remind" and "own reminder") and on
 * the occurrence's changed values for one time (`OccurrenceOverrides.ownReminder`,
 * AC-2). The planner never changes a task, so what is checked here is:
 * - a moved occurrence keeps the own reminder changed for that time, with the
 *   same clock time on its new day;
 * - the reminder fields never change where or when the planner puts a task:
 *   a plan with them gives exactly the same occurrences and moves as the same
 *   plan without them, and an own reminder does not turn an open task into a
 *   fixed-time one.
 *
 * Expected API as in the domain `TaskReminderFieldsTest`.
 *
 * The days: Monday 14 December 2026 onward. Waking hours 08:00 to 22:00. Each
 * day holds 4 energy points and 6 tasks.
 */
class ReminderFieldsTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val tuesdayMorning = Now(tuesday, LocalTime(9, 0))
    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))
    private val fourPointsSixTasks = DayLimit(energy = 4, tasks = 6)
    private val quarterToEight = LocalTime(7, 45)

    private fun scenario(now: Now = tuesdayMorning) = PlanScenario(now, fourPointsSixTasks, sameDaySettings)

    /** Laundry on [day]: movable, open for the day, 1 point, with an optional own reminder. */
    private fun laundry(
        day: LocalDate,
        ownReminder: LocalTime? = null,
    ): Task =
        Task.create(
            id = TaskId("Laundry"),
            title = "Laundry",
            date = day,
            type = TaskType.HOUSEHOLD,
            anchored = false,
            energy = Energy(1),
            repeat = RepeatRule.None,
            ownReminder = ownReminder,
        )

    /** Call the bank on Tuesday at 10:00: movable, fixed time, morning, 1 point. */
    private fun callTheBank(remindBefore: RemindBefore): Task =
        Task.create(
            id = TaskId("Call the bank"),
            title = "Call the bank",
            date = tuesday,
            type = TaskType.OTHER,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(10, 0),
            preferredTime = PreferredTime.MORNING,
            anchored = false,
            energy = Energy(1),
            repeat = RepeatRule.None,
            remindBefore = remindBefore,
        )

    private fun PlanScenario.postpone(id: TaskId): PlanResult {
        val input = input()
        return Planner.postponeToAnotherDay(input, occurrence(id), input.now)
    }

    // ------------------------------------------------------------ own reminder for one time

    @Test
    fun `AC-1 a re-planned open task keeps the clock time of the own reminder changed for that time`() {
        // Tuesday 09:00. Laundry was left undone on Monday; this time it has its own reminder at 07:45.
        val scenario = scenario()
        val changed = OccurrenceOverrides(ownReminder = quarterToEight)
        val occurrence = Occurrence(TaskId("Laundry"), monday, null, overrides = changed)
        val id = scenario.series(laundry(monday), listOf(occurrence))

        val placed = scenario.replan().planned(id)

        assertTrue(placed.date > monday, "re-planned to a later day: $placed")
        assertEquals(quarterToEight, placed.overrides?.ownReminder)
    }

    @Test
    fun `AC-1 a postponed open task keeps the clock time of the own reminder changed for that time`() {
        // Tuesday 15:00. Laundry on Tuesday has its own reminder at 07:45 this time; the user postpones it.
        val scenario = scenario(now = tuesdayAfternoon)
        val changed = OccurrenceOverrides(title = "Laundry and towels", ownReminder = quarterToEight)
        val occurrence = Occurrence(TaskId("Laundry"), tuesday, null, overrides = changed)
        val id = scenario.series(laundry(tuesday), listOf(occurrence))

        val placed = Replanned(scenario.postpone(id).occurrences).planned(id)

        assertNotEquals(tuesday, placed.date, "postponed to another day: $placed")
        assertEquals(changed, placed.overrides)
    }

    // ------------------------------------------------------------ reminders never change the plan

    @Test
    fun `AC-1 an open task with its own reminder is re-planned as open for the day and not at the reminder time`() {
        // Tuesday 09:00. Laundry with its own reminder at 07:45 was left undone on Monday.
        val scenario = scenario()
        val task = laundry(monday, ownReminder = quarterToEight)
        val id = scenario.series(task, listOf(Occurrence(task.id, monday, null)))

        val placed = scenario.replan().planned(id)

        assertTrue(placed.date > monday, "re-planned to a later day: $placed")
        assertNull(placed.time, "still open for the day: $placed")
    }

    @Test
    fun `AC-1 an own reminder on an open task changes nothing in the planner's result`() {
        // Tuesday 09:00. Laundry was left undone on Monday, once with and once without its own reminder.
        val withReminder = scenario()
        val reminded = laundry(monday, ownReminder = quarterToEight)
        withReminder.series(reminded, listOf(Occurrence(reminded.id, monday, null)))
        withReminder.anchored("Dentist", tuesday, energy = 3)
        val without = scenario()
        val plain = laundry(monday)
        without.series(plain, listOf(Occurrence(plain.id, monday, null)))
        without.anchored("Dentist", tuesday, energy = 3)

        assertEquals(without.result(), withReminder.result())
    }

    @Test
    fun `AC-1 a fixed-time task is moved to the same new slot whatever its Remind choice`() {
        // Tuesday 11:30. Call the bank at 10:00 was not done; its 30 minutes and the grace period of 30 have passed.
        val now = Now(tuesday, LocalTime(11, 30))
        val results =
            RemindBefore.entries.associateWith { choice ->
                val scenario = scenario(now = now)
                val task = callTheBank(choice)
                scenario.series(task, listOf(Occurrence(task.id, tuesday, LocalTime(10, 0))))
                scenario.result()
            }

        val atTime = results.getValue(RemindBefore.AT_TIME)
        assertTrue(atTime.moves.isNotEmpty(), "precondition: the planner moves Call the bank: $atTime")
        results.forEach { (choice, result) -> assertEquals(atTime, result, "Remind $choice") }
    }
}
