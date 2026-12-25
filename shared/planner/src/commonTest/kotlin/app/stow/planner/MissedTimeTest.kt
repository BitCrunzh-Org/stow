package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.Energy
import app.stow.domain.MissedTasks
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.UserSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * T-13: where a fixed-time occurrence goes when it is re-planned because its
 * time passed (AC-10, with AC-2 and AC-9). Expected values come from spec 001
 * AC-2, AC-9 and AC-10 and the owner answers summarized there:
 *
 * - #11: a fixed-time task with no time is treated as open for the day;
 * - #12: a time outside morning, afternoon and evening takes the nearest time
 *   of day (07:30 is morning, 22:30 is evening);
 * - #18: the occurrence is not placed in the rest of the same time of day
 *   today; it moves to that time of day on a later day;
 * - #39: it is never placed later the same day, not even by the any-time
 *   fallback; only later days. The owner changed this on 2026-12-25 for an
 *   occurrence that is re-planned the same day, see [SameDaySlotTest]. Here
 *   the user has "At the end of the day" for missed tasks (AC-11), for which
 *   it still holds: nothing moves when the time passes, and when Saturday
 *   ends (22:00) the occurrence goes to a later day;
 * - #17: on that day it keeps its original time if that fits, else it takes
 *   the nearest fitting 30-minute grid time in the same time of day;
 * - #19: the slot plus the task's own rest after must be free.
 *
 * The worked example is the *Tasks* spec "a task that keeps sliding", step 1:
 * vacuuming is planned for Saturday at 10:00, Sunday 08:00-13:00 is busy for a
 * family visit, and when Saturday ends it moves to Monday at 10:00. Here
 * vacuuming does not repeat, so that cancel near next repeat plays no part.
 *
 * Everything goes through [Planner.replan]. Days: Saturday 19, Sunday 20 and
 * Monday 21 December 2026. Limits are 8 points and 6 tasks every day; waking
 * hours 08-22; morning 08-12, afternoon 12-17, evening 17-22.
 */
class MissedTimeTest {
    private val saturday = LocalDate(2026, 12, 19)
    private val sunday = LocalDate(2026, 12, 20)
    private val monday = LocalDate(2026, 12, 21)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ): LocalTime = LocalTime(hour, minute)

    private fun scenario(now: Now): PlanScenario =
        PlanScenario(
            now,
            DayLimit(energy = 8, tasks = 6),
            UserSettings.DEFAULT.copy(missedTasks = MissedTasks.END_OF_DAY),
        )

    /** Saturday when the day ends. */
    private val saturdayEnds = Now(saturday, at(22))

    /** Asserts that nothing in this scenario moves on Saturday at [time], although the time of its task passed. */
    private fun PlanScenario.assertStaysAt(time: LocalTime) {
        val during = input().copy(now = Now(saturday, time))
        assertEquals(during.occurrences, Planner.replan(during).occurrences, "nothing moves at $time")
    }

    /**
     * A movable Household task (energy 2, Normal) set to a fixed [time] on [on],
     * or to fixed time with no time when [time] is null. Its preferred time of
     * day is taken from the time, as the task model does. Returns its id.
     */
    @Suppress("LongParameterList")
    private fun PlanScenario.household(
        name: String,
        on: LocalDate,
        time: LocalTime?,
        restAfter: Duration = Duration.ZERO,
        anchored: Boolean = false,
    ): TaskId {
        val task =
            Task.create(
                id = TaskId(name),
                title = name,
                date = on,
                type = TaskType.HOUSEHOLD,
                timeMode = TimeMode.FIXED_TIME,
                time = time,
                anchored = anchored,
                restAfter = restAfter,
                repeat = RepeatRule.None,
            )
        return series(task, listOf(Occurrence(task.id, on, time)))
    }

    /** An Anchored appointment at [time] on [on] taking [minutes]; it blocks that time. */
    private fun PlanScenario.appointment(
        name: String,
        on: LocalDate,
        time: LocalTime,
        minutes: Int,
    ): TaskId {
        val task =
            Task.create(
                id = TaskId(name),
                title = name,
                date = on,
                type = TaskType.APPOINTMENT,
                time = time,
                duration = minutes.minutes,
                energy = Energy(1),
            )
        return series(task, listOf(Occurrence(task.id, on, time)))
    }

    private fun busy(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
        restAfter: Duration = Duration.ZERO,
    ): BusyBlock = BusyBlock(setOf(day), start, end, 0, restAfter, emptyList())

    private fun Replanned.slotOf(id: TaskId): Slot = planned(id).let { Slot(it.date, it.time) }

    // ------------------------------------------------------------ #18 and #39 not later the same day

    @Test
    fun `AC-10 vacuuming missed on Saturday goes to Monday 10 00 when Sunday morning is busy`() {
        // Worked example "a task that keeps sliding", step 1. The rest of Saturday is free but not used.
        val scenario = scenario(saturdayEnds)
        scenario.busy(busy(DayOfWeek.SUNDAY, at(8), at(13)))
        val vacuuming = scenario.household("Vacuuming", saturday, at(10))

        scenario.assertStaysAt(at(11))
        val result = scenario.replan()

        assertEquals(Slot(monday, at(10)), result.slotOf(vacuuming))
    }

    @Test
    fun `AC-10 a task missed in the morning is not placed in the rest of this morning`() {
        // Vacuuming was at 10 00. At 11 00 Saturday 11 30 is free, but the task moves to a later morning.
        val scenario = scenario(saturdayEnds)
        val vacuuming = scenario.household("Vacuuming", saturday, at(10))

        scenario.assertStaysAt(at(11))
        val result = scenario.replan()

        assertNotEquals(saturday, result.dateOf(vacuuming))
    }

    @Test
    fun `AC-10 a task missed in the afternoon is not placed in the rest of this afternoon`() {
        // A call was at 14 00. At 15 00 15 30 and 16 30 are free today, but it stays; it moves to Sunday afternoon.
        val scenario = scenario(saturdayEnds)
        val call = scenario.household("Call the landlord", saturday, at(14))

        scenario.assertStaysAt(at(15))
        val result = scenario.replan()

        assertEquals(Slot(sunday, at(14)), result.slotOf(call))
    }

    @Test
    fun `AC-10 a missed task with no later afternoon in the look-ahead takes a slot on a later day not this evening`() {
        // Every afternoon 12-17 is busy except today's. The call was at 14 00.
        // No later afternoon fits, so it takes the nearest slot at any time, but not later today (#39):
        // at 15 00 it takes neither the rest of this afternoon nor this evening, though 17 00 today is free. Sunday is
        // free outside the afternoon, so it goes to Sunday when Saturday ends.
        val scenario = scenario(saturdayEnds)
        val everyDay = DayOfWeek.entries.toSet()
        val afternoons = BusyBlock(everyDay, at(12), at(17), 0, Duration.ZERO, pauses = listOf(saturday..saturday))
        scenario.busy(afternoons)
        val call = scenario.household("Call the landlord", saturday, at(14))

        scenario.assertStaysAt(at(15))
        val result = scenario.replan()

        assertEquals(sunday, result.dateOf(call))
        assertEquals(OccurrenceStatus.PLANNED, result.planned(call).status)
    }

    @Test
    fun `AC-10 a task missed in the morning with no later morning free goes to a later day not this afternoon`() {
        // Every morning 08-12 is busy except today's. Vacuuming was at 10 00. No later morning in the
        // look-ahead fits, so the any-time fallback applies. This afternoon is free, but at the end of the day a
        // missed task only goes to later days (#39); Sunday afternoon is free, so it goes to Sunday.
        val scenario = scenario(saturdayEnds)
        val everyDay = DayOfWeek.entries.toSet()
        val mornings = BusyBlock(everyDay, at(8), at(12), 0, Duration.ZERO, pauses = listOf(saturday..saturday))
        scenario.busy(mornings)
        val vacuuming = scenario.household("Vacuuming", saturday, at(10))

        scenario.assertStaysAt(at(11))
        val result = scenario.replan()

        assertEquals(sunday, result.dateOf(vacuuming))
        assertEquals(OccurrenceStatus.PLANNED, result.planned(vacuuming).status)
    }

    @Test
    fun `AC-10 an Anchored task missed in the morning is never moved to a later morning`() {
        // Saturday ends. An Anchored fixed-time task at 10 00 stays on its day at its time.
        val scenario = scenario(saturdayEnds)
        val medicine = scenario.household("Medicine", saturday, at(10), anchored = true)
        val before = scenario.occurrence(medicine)

        scenario.assertStaysAt(at(11))
        val result = scenario.replan()

        assertEquals(before.copy(status = OccurrenceStatus.MISSED), result.only(medicine))
    }

    // ------------------------------------------------------------ #17 the time on the later day

    @Test
    fun `AC-10 a missed task keeps its original time on the later day when that time fits`() {
        // Vacuuming was at 10 00. Sunday is empty, so it goes to Sunday 10 00, not 08 00.
        val scenario = scenario(saturdayEnds)
        val vacuuming = scenario.household("Vacuuming", saturday, at(10))

        val result = scenario.replan()

        assertEquals(Slot(sunday, at(10)), result.slotOf(vacuuming))
    }

    @Test
    fun `AC-10 a missed task keeps an original time that is off the 30-minute grid`() {
        // Vacuuming was at 10 15. Sunday 10 15 fits, so it keeps 10 15.
        val scenario = scenario(saturdayEnds)
        val vacuuming = scenario.household("Vacuuming", saturday, at(10, 15))

        val result = scenario.replan()

        assertEquals(Slot(sunday, at(10, 15)), result.slotOf(vacuuming))
    }

    @Test
    fun `AC-10 a missed task takes the nearest earlier grid time when its original time is taken`() {
        // Sunday has a dentist 10 00-11 00. 09 30 is 30 minutes from 10 00; 11 00 is 60 minutes away.
        val scenario = scenario(saturdayEnds)
        scenario.appointment("Dentist", sunday, at(10), minutes = 60)
        val vacuuming = scenario.household("Vacuuming", saturday, at(10))

        val result = scenario.replan()

        assertEquals(Slot(sunday, at(9, 30)), result.slotOf(vacuuming))
    }

    @Test
    fun `AC-10 a missed task takes the nearest later grid time when its original time is taken`() {
        // Sunday is busy 09 00-10 30. 10 30 is 30 minutes from 10 00; 08 30 also fits but is 90 minutes away.
        val scenario = scenario(saturdayEnds)
        scenario.busy(busy(DayOfWeek.SUNDAY, at(9), at(10, 30)))
        val vacuuming = scenario.household("Vacuuming", saturday, at(10))

        val result = scenario.replan()

        assertEquals(Slot(sunday, at(10, 30)), result.slotOf(vacuuming))
    }

    @Test
    fun `AC-10 a missed task stays in its time of day on the later day rather than the nearest time outside it`() {
        // Sunday is busy 08 00-11 30. The only free morning time is 11 30, 90 minutes from 10 00.
        val scenario = scenario(saturdayEnds)
        scenario.busy(busy(DayOfWeek.SUNDAY, at(8), at(11, 30)))
        val vacuuming = scenario.household("Vacuuming", saturday, at(10))

        val result = scenario.replan()

        assertEquals(Slot(sunday, at(11, 30)), result.slotOf(vacuuming))
    }

    // ------------------------------------------------------------ #19 with #17 the task's own rest after

    @Test
    fun `AC-9 a missed task does not keep its original time when its own rest after would run into another task`() {
        // Vacuuming 10 00-10 30 with 30 minutes of rest after. Sunday has a dentist at 10 45, so 10 00 would
        // rest into it. 09 30 rests until 10 30 and is the nearest grid time that fits.
        val scenario = scenario(saturdayEnds)
        scenario.appointment("Dentist", sunday, at(10, 45), minutes = 30)
        val vacuuming = scenario.household("Vacuuming", saturday, at(10), restAfter = 30.minutes)

        val result = scenario.replan()

        assertEquals(Slot(sunday, at(9, 30)), result.slotOf(vacuuming))
    }

    // ------------------------------------------------------------ #12 time outside the times of day

    @Test
    fun `AC-10 a missed task at 22 30 moves to the evening on the later day at the nearest time that fits`() {
        // 22 30 is after the evening, so its time of day is evening. It is over at 23 00, after the day ends.
        // Sunday 22 30 is outside waking hours; the nearest evening grid time that fits is 21 30.
        val scenario = scenario(Now(saturday, at(23)))
        val walk = scenario.household("Evening walk", saturday, at(22, 30))

        val result = scenario.replan()

        assertEquals(Slot(sunday, at(21, 30)), result.slotOf(walk))
    }

    @Test
    fun `AC-10 a missed task at 07 30 moves to the morning on the later day at the nearest time that fits`() {
        // 07 30 is before the morning, so its time of day is morning. It does
        // not take the rest of this morning. Sunday 07 30 is before waking hours, so 08 00.
        val scenario = scenario(saturdayEnds)
        val stretch = scenario.household("Morning stretch", saturday, at(7, 30))

        scenario.assertStaysAt(at(8, 30))
        val result = scenario.replan()

        assertEquals(Slot(sunday, at(8)), result.slotOf(stretch))
    }

    // ------------------------------------------------------------ #11 fixed time with no time

    @Test
    fun `AC-10 a fixed-time task with no time is not re-planned before its day ends`() {
        // Saturday 15 00. With no time there is no time to pass, so it stays on Saturday.
        val scenario = scenario(Now(saturday, at(15)))
        val laundry = scenario.household("Laundry", saturday, time = null)
        val before = scenario.occurrence(laundry)

        val result = scenario.replan()

        result.assertUntouched(before)
    }

    @Test
    fun `AC-10 a fixed-time task with no time moves to the next day with no time when its day ends`() {
        // Saturday 22 00, the end of waking hours. Like a task open for the day, it goes to Sunday, not at a time.
        val scenario = scenario(saturdayEnds)
        val laundry = scenario.household("Laundry", saturday, time = null)

        val result = scenario.replan()

        assertEquals(sunday, result.dateOf(laundry))
        assertNull(result.planned(laundry).time)
        assertEquals(OccurrenceStatus.PLANNED, result.planned(laundry).status)
    }
}
