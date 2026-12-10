package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.SLOT_GRID_MINUTES
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.TimeRange
import app.stow.domain.TimesOfDay
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * T-5 finding a slot: fit rules (AC-9) and search order (AC-10). Expected values
 * come from spec 001 AC-9 and AC-10 and the *Tasks* spec section "Finding a slot":
 *
 * - a slot fits when the day has room for the task's energy and one more task,
 *   the task's whole duration is inside waking hours and clear of busy time,
 *   busy time's rest after, other fixed-time tasks and their rest after, and the
 *   day is not after the task's Done by date;
 * - the search looks up to the look-ahead (14 days by default) for the nearest
 *   fitting slot in the preferred time of day, starting later today if that part
 *   of today has not passed, else the nearest fitting slot at any time;
 *   preferred time "any" goes straight to the nearest fitting slot;
 * - open-for-the-day tasks are placed on a day, not at a time, and so is a
 *   fixed-time task with no time (owner answer to #11);
 * - the slot plus the task's own rest after must be free (owner answer to #19);
 * - new start times are on the 30-minute grid; times of day default to morning
 *   08-12, afternoon 12-17, evening 17-22 and can be adjusted.
 *
 * "Room for the task" means the day stays within both limits once the task is
 * added (reaching a limit exactly is allowed). The *Tasks* worked example
 * "pushing a hard afternoon" shows this: Wednesday at 7 of 8 points still takes
 * no 2-point task ("it would make 9 points"), while 5 then 7 points were fine.
 *
 * Expected API (Slots.kt, package app.stow.planner):
 *
 *     data class Slot(val date: LocalDate, val time: LocalTime?)   // time null = open for the day
 *     internal fun fits(input: PlanInput, task: Task, slot: Slot): Boolean
 *     internal fun findSlot(input: PlanInput, task: Task): Slot?   // null = nothing in the look-ahead
 *
 * The searches here are not caused by a passed time. What happens to a fixed-time
 * occurrence re-planned because its time passed (owner answers to #12, #17 and
 * #18) is tested through `Planner.replan` in MissedTimeTest.
 *
 * The task being placed is in `input.tasks` but has no occurrence in
 * `input.occurrences`; those are the occurrences already on the calendar.
 * Waking hours are the same in `input.waking` and `input.settings.wakingHours`.
 *
 * The week used: Monday 14 to Sunday 20 December 2026 and on. Limits are
 * 8 energy points and 6 tasks per day, as in the *Tasks* worked examples.
 */
private const val MAX_CHORE_ENERGY = 3

class SlotsTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private val eightPointsSixTasks = DayLimits.everyDay(DayLimit(energy = 8, tasks = 6))

    private val morning = TimeRange(LocalTime(8, 0), LocalTime(12, 0))
    private val evening = TimeRange(LocalTime(17, 0), LocalTime(22, 0))

    // ------------------------------------------------------------ scenario helpers

    private var nextId = 0

    private fun at(
        hour: Int,
        minute: Int = 0,
    ): LocalTime = LocalTime(hour, minute)

    /** A movable Household task, open for the day, of the given energy, planned on [date]. */
    private fun chore(
        date: LocalDate,
        energy: Int = 2,
        doneBy: LocalDate? = null,
    ): Task =
        Task.create(
            id = TaskId("chore-${nextId++}"),
            title = "Chore",
            date = date,
            type = TaskType.HOUSEHOLD,
            energy = Energy(energy),
            doneBy = doneBy,
        )

    /** A movable fixed-time task of energy 1 at [time] on [date]. */
    @Suppress("LongParameterList")
    private fun appointment(
        date: LocalDate,
        time: LocalTime,
        duration: Duration = 30.minutes,
        restAfter: Duration = Duration.ZERO,
        preferredTime: PreferredTime? = null,
        doneBy: LocalDate? = null,
    ): Task =
        Task.create(
            id = TaskId("fixed-${nextId++}"),
            title = "Fixed",
            date = date,
            type = TaskType.OTHER,
            timeMode = TimeMode.FIXED_TIME,
            time = time,
            preferredTime = preferredTime,
            duration = duration,
            restAfter = restAfter,
            energy = Energy(1),
            doneBy = doneBy,
        )

    /** A movable task set to fixed time but given no time (owner answer to #11: open for the day). */
    private fun fixedWithoutTime(date: LocalDate): Task =
        Task.create(
            id = TaskId("no-time-${nextId++}"),
            title = "Fill in the form",
            date = date,
            type = TaskType.OTHER,
            timeMode = TimeMode.FIXED_TIME,
            energy = Energy(1),
        )

    private fun Task.occurrence(status: OccurrenceStatus = OccurrenceStatus.PLANNED): Occurrence =
        Occurrence(taskId = id, date = date, time = time, status = status)

    /**
     * Planned chores on [date] holding exactly [energy] points across exactly [count] tasks,
     * each chore 1-3 points (the energy scale), spread as evenly as possible.
     */
    private fun dayHolding(
        date: LocalDate,
        energy: Int,
        count: Int,
    ): List<Task> {
        require(count >= 1 && energy in count..count * MAX_CHORE_ENERGY) {
            "Cannot hold $energy points in $count chores of 1-$MAX_CHORE_ENERGY points each"
        }
        val base = energy / count
        val extra = energy % count
        return List(count) { i -> chore(date, energy = if (i < extra) base + 1 else base) }
    }

    /** A day already at 8 points across 4 tasks (2 + 2 + 2 + 2): no room for any more energy. */
    private fun fullDay(date: LocalDate): List<Task> = dayHolding(date, energy = 8, count = 4)

    @Suppress("LongParameterList")
    private fun busy(
        days: Set<DayOfWeek>,
        start: LocalTime,
        end: LocalTime,
        energy: Int = 0,
        restAfter: Duration = Duration.ZERO,
        pauses: List<ClosedRange<LocalDate>> = emptyList(),
    ): BusyBlock = BusyBlock(days, start, end, energy, restAfter, pauses)

    @Suppress("LongParameterList")
    private fun inputOf(
        now: Now,
        placing: Task,
        onCalendar: List<Task> = emptyList(),
        occurrences: List<Occurrence> = onCalendar.map { it.occurrence() },
        busy: List<BusyBlock> = emptyList(),
        settings: UserSettings = UserSettings.DEFAULT,
    ): PlanInput =
        PlanInput(
            now = now,
            tasks = onCalendar + placing,
            occurrences = occurrences,
            limits = eightPointsSixTasks,
            waking = settings.wakingHours,
            busy = busy,
            settings = settings,
        )

    /** Fit checks do not depend on the current time; they all run "now" on Monday 07:00. */
    private val mondayEarly = Now(monday, at(7))

    @Suppress("LongParameterList")
    private fun fitsAt(
        task: Task,
        date: LocalDate,
        time: LocalTime?,
        onCalendar: List<Task> = emptyList(),
        occurrences: List<Occurrence> = onCalendar.map { it.occurrence() },
        busy: List<BusyBlock> = emptyList(),
        settings: UserSettings = UserSettings.DEFAULT,
    ): Boolean = fits(inputOf(mondayEarly, task, onCalendar, occurrences, busy, settings), task, Slot(date, time))

    private fun assertOnGrid(time: LocalTime?) {
        assertNotNull(time, "a fixed-time task is placed at a time")
        assertEquals(0, time.second)
        assertEquals(0, time.minute % SLOT_GRID_MINUTES, "start $time is not on the 30-minute grid")
    }

    private fun assertWithin(
        range: TimeRange,
        time: LocalTime?,
    ) {
        assertNotNull(time)
        assertTrue(time in range, "start $time is not inside $range")
    }

    private val everyDay = DayOfWeek.entries.toSet()

    // ---------------------------------------------------------------- AC-9 room on the day

    @Test
    fun `AC-9 a 2-point task fits on a day with 6 of 8 points used and reaches the limit exactly`() {
        // Tuesday: 6 points across 3 tasks. Adding 2 points makes 8 of 8, 4 of 6 tasks.
        val laundry = chore(tuesday, energy = 2)

        assertTrue(fitsAt(laundry, tuesday, null, onCalendar = dayHolding(tuesday, energy = 6, count = 3)))
    }

    @Test
    fun `AC-9 a 2-point task does not fit on a day with 7 of 8 points used`() {
        // Worked example: Shopping no longer fits on Wednesday because it would make 9 points.
        val shopping = chore(wednesday, energy = 2)

        assertFalse(fitsAt(shopping, wednesday, null, onCalendar = dayHolding(wednesday, energy = 7, count = 5)))
    }

    @Test
    fun `AC-9 a task fits on a day with 5 of 6 tasks and becomes the sixth`() {
        // Tuesday: 5 light tasks of 1 point each. One more makes 6 of 6 tasks, 6 of 8 points.
        val call = chore(tuesday, energy = 1)

        assertTrue(fitsAt(call, tuesday, null, onCalendar = dayHolding(tuesday, energy = 5, count = 5)))
    }

    @Test
    fun `AC-9 a light task does not fit on a day that already has 6 of 6 tasks`() {
        // Tuesday: 6 light tasks, 6 of 8 points. A 1-point task would be the seventh task.
        val call = chore(tuesday, energy = 1)

        assertFalse(fitsAt(call, tuesday, null, onCalendar = dayHolding(tuesday, energy = 6, count = 6)))
    }

    @Test
    fun `AC-9 busy time energy takes room on the day`() {
        // Tuesday: work 08-15 costing 4 points plus 3 points of chores. A 2-point task would make 9 of 8.
        val work = busy(setOf(DayOfWeek.TUESDAY), at(8), at(15), energy = 4)
        val laundry = chore(tuesday, energy = 2)

        val fits = fitsAt(laundry, tuesday, null, onCalendar = dayHolding(tuesday, 3, 2), busy = listOf(work))

        assertFalse(fits)
    }

    @Test
    fun `AC-9 paused busy time gives its energy back so the task fits`() {
        // Same Tuesday, but work is paused for the whole week.
        val work = busy(setOf(DayOfWeek.TUESDAY), at(8), at(15), energy = 4, pauses = listOf(monday..friday))
        val laundry = chore(tuesday, energy = 2)

        val fits = fitsAt(laundry, tuesday, null, onCalendar = dayHolding(tuesday, 3, 2), busy = listOf(work))

        assertTrue(fits)
    }

    @Test
    fun `AC-9 a task already done on the day takes no room`() {
        // Tuesday: 8 points of chores, but 7 of them (3 + 3 + 1) are already done. 1 + 2 makes 3 of 8.
        val done = listOf(chore(tuesday, energy = 3), chore(tuesday, energy = 3), chore(tuesday, energy = 1))
        val planned = chore(tuesday, energy = 1)
        val laundry = chore(tuesday, energy = 2)
        val occurrences = done.map { it.occurrence(OccurrenceStatus.DONE) } + planned.occurrence()

        assertTrue(fitsAt(laundry, tuesday, null, onCalendar = done + planned, occurrences = occurrences))
    }

    @Test
    fun `AC-9 a fixed-time task also needs room on the day`() {
        // Tuesday has 8 of 8 points; a 1-point appointment at 10 is free in time but the day has no room.
        val call = appointment(tuesday, at(10))

        assertFalse(fitsAt(call, tuesday, at(10), onCalendar = fullDay(tuesday)))
    }

    // ---------------------------------------------------------------- AC-9 waking hours

    @Test
    fun `AC-9 a fixed-time task fits at the start of waking hours`() {
        val call = appointment(tuesday, at(8))

        assertTrue(fitsAt(call, tuesday, at(8)))
    }

    @Test
    fun `AC-9 a fixed-time task does not fit before waking hours`() {
        // Waking hours are 08-22 by default; 07 30 is before them.
        val call = appointment(tuesday, at(7, 30))

        assertFalse(fitsAt(call, tuesday, at(7, 30)))
    }

    @Test
    fun `AC-9 a one-hour task fits when it ends exactly at the end of waking hours`() {
        // 21 to 22 ends as the day ends.
        val call = appointment(tuesday, at(21), duration = 60.minutes)

        assertTrue(fitsAt(call, tuesday, at(21)))
    }

    @Test
    fun `AC-9 a one-hour task does not fit when it would run past the end of waking hours`() {
        // 21 30 to 22 30 runs half an hour past 22.
        val call = appointment(tuesday, at(21, 30), duration = 60.minutes)

        assertFalse(fitsAt(call, tuesday, at(21, 30)))
    }

    @Test
    fun `AC-9 waking hours of the slot weekday apply`() {
        // The user sleeps in on Saturdays: waking hours 10-22. Other days 08-22.
        val hours =
            WakingHours(
                DayOfWeek.entries.associateWith {
                    if (it == DayOfWeek.SATURDAY) TimeRange(at(10), at(22)) else TimeRange(at(8), at(22))
                },
            )
        val settings = UserSettings.DEFAULT.copy(wakingHours = hours)
        val call = appointment(friday, at(9))

        assertTrue(fitsAt(call, friday, at(9), settings = settings))
        assertFalse(fitsAt(call, saturday, at(9), settings = settings))
    }

    // ---------------------------------------------------------------- AC-9 busy time

    @Test
    fun `AC-9 a fixed-time task does not fit inside busy time`() {
        // School on Tuesday 08-15.
        val school = busy(setOf(DayOfWeek.TUESDAY), at(8), at(15))
        val call = appointment(tuesday, at(11))

        assertFalse(fitsAt(call, tuesday, at(11), busy = listOf(school)))
    }

    @Test
    fun `AC-9 a fixed-time task does not fit when it runs into busy time`() {
        // A treatment session on Tuesday 10-12. A one-hour task at 09 30 would run until 10 30.
        val treatment = busy(setOf(DayOfWeek.TUESDAY), at(10), at(12))
        val call = appointment(tuesday, at(9, 30), duration = 60.minutes)

        assertFalse(fitsAt(call, tuesday, at(9, 30), busy = listOf(treatment)))
    }

    @Test
    fun `AC-9 a fixed-time task fits when it ends exactly as busy time starts`() {
        // A treatment session on Tuesday 10-12. A half-hour task at 09 30 ends at 10.
        val treatment = busy(setOf(DayOfWeek.TUESDAY), at(10), at(12))
        val call = appointment(tuesday, at(9, 30))

        assertTrue(fitsAt(call, tuesday, at(9, 30), busy = listOf(treatment)))
    }

    @Test
    fun `AC-9 a fixed-time task does not fit in the rest after busy time`() {
        // School on Tuesday 08-15 with an hour of rest after: nothing before 16.
        val school = busy(setOf(DayOfWeek.TUESDAY), at(8), at(15), restAfter = 60.minutes)
        val call = appointment(tuesday, at(15, 30))

        assertFalse(fitsAt(call, tuesday, at(15, 30), busy = listOf(school)))
    }

    @Test
    fun `AC-9 a fixed-time task fits once the rest after busy time is over`() {
        val school = busy(setOf(DayOfWeek.TUESDAY), at(8), at(15), restAfter = 60.minutes)
        val call = appointment(tuesday, at(16))

        assertTrue(fitsAt(call, tuesday, at(16), busy = listOf(school)))
    }

    @Test
    fun `AC-9 busy time on another weekday does not block the slot`() {
        // School is on Mondays only; Tuesday 11 is free.
        val school = busy(setOf(DayOfWeek.MONDAY), at(8), at(15))
        val call = appointment(tuesday, at(11))

        assertTrue(fitsAt(call, tuesday, at(11), busy = listOf(school)))
    }

    @Test
    fun `AC-9 paused busy time does not block the slot`() {
        // School on Tuesday 08-15, paused for the week of 14 to 18 December.
        val school = busy(setOf(DayOfWeek.TUESDAY), at(8), at(15), pauses = listOf(monday..friday))
        val call = appointment(tuesday, at(11))

        assertTrue(fitsAt(call, tuesday, at(11), busy = listOf(school)))
    }

    // ---------------------------------------------------------------- AC-9 other fixed-time tasks

    @Test
    fun `AC-9 a fixed-time task does not fit on top of another fixed-time task`() {
        // Psychologist on Tuesday 14-15.
        val psychologist = appointment(tuesday, at(14), duration = 60.minutes)
        val call = appointment(tuesday, at(14, 30))

        assertFalse(fitsAt(call, tuesday, at(14, 30), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a fixed-time task does not fit when it runs into another fixed-time task`() {
        // Psychologist on Tuesday 14-15. A one-hour task at 13 30 would run until 14 30.
        val psychologist = appointment(tuesday, at(14), duration = 60.minutes)
        val call = appointment(tuesday, at(13, 30), duration = 60.minutes)

        assertFalse(fitsAt(call, tuesday, at(13, 30), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a fixed-time task fits when it ends exactly as another fixed-time task starts`() {
        val psychologist = appointment(tuesday, at(14), duration = 60.minutes)
        val call = appointment(tuesday, at(13, 30))

        assertTrue(fitsAt(call, tuesday, at(13, 30), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a fixed-time task does not fit in the rest after another fixed-time task`() {
        // Psychologist on Tuesday 14-15 with an hour of rest after: nothing before 16.
        val psychologist = appointment(tuesday, at(14), duration = 60.minutes, restAfter = 60.minutes)
        val call = appointment(tuesday, at(15, 30))

        assertFalse(fitsAt(call, tuesday, at(15, 30), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a fixed-time task fits once the rest after another fixed-time task is over`() {
        val psychologist = appointment(tuesday, at(14), duration = 60.minutes, restAfter = 60.minutes)
        val call = appointment(tuesday, at(16))

        assertTrue(fitsAt(call, tuesday, at(16), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a fixed-time task on another day does not block the time`() {
        // Psychologist on Wednesday 14-15; Tuesday 14 is free.
        val psychologist = appointment(wednesday, at(14), duration = 60.minutes)
        val call = appointment(tuesday, at(14))

        assertTrue(fitsAt(call, tuesday, at(14), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a task open for the day does not block any time`() {
        // Laundry is open for Tuesday; it has no time, so 10 on Tuesday is free.
        val laundry = chore(tuesday, energy = 2)
        val call = appointment(tuesday, at(10))

        assertTrue(fitsAt(call, tuesday, at(10), onCalendar = listOf(laundry)))
    }

    // ---------------------------------------------------------------- AC-9 the task's own rest after (#19)
    // The slot plus the task's own rest after may not overlap busy time or another fixed-time task.

    @Test
    fun `AC-9 a task does not fit when its own rest after runs into another fixed-time task`() {
        // Psychologist on Tuesday 14-15. A half-hour call at 13 30 with 15 minutes of rest after rests until 14 15.
        val psychologist = appointment(tuesday, at(14), duration = 60.minutes)
        val call = appointment(tuesday, at(13, 30), restAfter = 15.minutes)

        assertFalse(fitsAt(call, tuesday, at(13, 30), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a task fits when its own rest after ends exactly as another fixed-time task starts`() {
        // Psychologist on Tuesday 14-15. A half-hour call at 13 00 with 30 minutes of rest after rests until 14 00.
        val psychologist = appointment(tuesday, at(14), duration = 60.minutes)
        val call = appointment(tuesday, at(13), restAfter = 30.minutes)

        assertTrue(fitsAt(call, tuesday, at(13), onCalendar = listOf(psychologist)))
    }

    @Test
    fun `AC-9 a task does not fit when its own rest after runs into busy time`() {
        // A treatment session on Tuesday 10-12. A half-hour task at 09 00 with an hour of rest after rests until 10 30.
        val treatment = busy(setOf(DayOfWeek.TUESDAY), at(10), at(12))
        val call = appointment(tuesday, at(9), restAfter = 60.minutes)

        assertFalse(fitsAt(call, tuesday, at(9), busy = listOf(treatment)))
    }

    @Test
    fun `AC-9 a task fits when its own rest after ends exactly as busy time starts`() {
        // A treatment session on Tuesday 10-12. A half-hour task at 09 00 with 30 minutes of rest rests until 10 00.
        val treatment = busy(setOf(DayOfWeek.TUESDAY), at(10), at(12))
        val call = appointment(tuesday, at(9), restAfter = 30.minutes)

        assertTrue(fitsAt(call, tuesday, at(9), busy = listOf(treatment)))
    }

    // ---------------------------------------------------------------- AC-9 Done by

    @Test
    fun `AC-9 a slot on the Done by date fits`() {
        // Call the bank, done by Friday.
        val bank = chore(tuesday, energy = 1, doneBy = friday)

        assertTrue(fitsAt(bank, friday, null))
    }

    @Test
    fun `AC-9 a slot after the Done by date does not fit`() {
        // Call the bank, done by Friday; Saturday is too late.
        val bank = chore(tuesday, energy = 1, doneBy = friday)

        assertFalse(fitsAt(bank, saturday, null))
    }

    @Test
    fun `AC-9 a fixed-time slot after the Done by date does not fit`() {
        val form = appointment(tuesday, at(10), doneBy = wednesday)

        assertTrue(fitsAt(form, wednesday, at(10)))
        assertFalse(fitsAt(form, thursday, at(10)))
    }

    // ---------------------------------------------------------------- AC-10 preferred time of day

    @Test
    fun `AC-10 a morning task finds the next half hour later this morning`() {
        // Monday 10 10. Morning runs until 12 and the day is empty, so the nearest morning slot is 10 30 today.
        val task = appointment(monday, at(9), preferredTime = PreferredTime.MORNING)

        val slot = findSlot(inputOf(Now(monday, at(10, 10)), task), task)

        assertEquals(Slot(monday, at(10, 30)), slot)
    }

    @Test
    fun `AC-10 a morning task skips busy time later this morning`() {
        // Monday 10 10, with a doctor visit (busy) 10-11 30. The next free morning half hour is 11 30.
        val doctor = busy(setOf(DayOfWeek.MONDAY), at(10), at(11, 30))
        val task = appointment(monday, at(9), preferredTime = PreferredTime.MORNING)

        val slot = findSlot(inputOf(Now(monday, at(10, 10)), task, busy = listOf(doctor)), task)

        assertEquals(Slot(monday, at(11, 30)), slot)
    }

    @Test
    fun `AC-10 a morning task skips another fixed-time task later this morning`() {
        // Monday 10 10, a dentist 10 30-11 30. The next free morning half hour is 11 30.
        val dentist = appointment(monday, at(10, 30), duration = 60.minutes)
        val task = appointment(monday, at(9), preferredTime = PreferredTime.MORNING)

        val slot = findSlot(inputOf(Now(monday, at(10, 10)), task, onCalendar = listOf(dentist)), task)

        assertEquals(Slot(monday, at(11, 30)), slot)
    }

    @Test
    fun `AC-10 a morning task waits for tomorrow morning when this morning has passed`() {
        // Monday 12 10: the afternoon is free, but the task prefers mornings, so it goes to Tuesday morning.
        val task = appointment(monday, at(9), preferredTime = PreferredTime.MORNING)

        val slot = findSlot(inputOf(Now(monday, at(12, 10)), task), task)

        assertNotNull(slot)
        assertEquals(tuesday, slot.date)
        assertWithin(morning, slot.time)
        assertOnGrid(slot.time)
    }

    @Test
    fun `AC-10 a morning task goes to the nearest day whose morning has a fitting slot`() {
        // Monday 12 10. Tuesday morning is all busy (08-12), so the nearest morning is Wednesday.
        val tuesdayMorning = busy(setOf(DayOfWeek.TUESDAY), at(8), at(12))
        val task = appointment(monday, at(9), preferredTime = PreferredTime.MORNING)

        val slot = findSlot(inputOf(Now(monday, at(12, 10)), task, busy = listOf(tuesdayMorning)), task)

        assertNotNull(slot)
        assertEquals(wednesday, slot.date)
        assertWithin(morning, slot.time)
        assertOnGrid(slot.time)
    }

    @Test
    fun `AC-10 a morning task skips a day with no room for it`() {
        // Monday 12 10. Tuesday already holds 8 of 8 points, so the task goes to Wednesday morning.
        val task = appointment(monday, at(9), preferredTime = PreferredTime.MORNING)

        val slot = findSlot(inputOf(Now(monday, at(12, 10)), task, onCalendar = fullDay(tuesday)), task)

        assertNotNull(slot)
        assertEquals(wednesday, slot.date)
        assertWithin(morning, slot.time)
    }

    @Test
    fun `AC-10 an afternoon task looked for in the morning takes the first fitting afternoon slot today`() {
        // Monday 09 00. Monday afternoon is busy 12-16 30, so the only free afternoon half hour is 16 30.
        val busyAfternoon = busy(setOf(DayOfWeek.MONDAY), at(12), at(16, 30))
        val task = appointment(monday, at(8), preferredTime = PreferredTime.AFTERNOON)

        val slot = findSlot(inputOf(Now(monday, at(9)), task, busy = listOf(busyAfternoon)), task)

        assertEquals(Slot(monday, at(16, 30)), slot)
    }

    @Test
    fun `AC-10 an evening task found late in the evening goes to tomorrow evening when today has no time left`() {
        // Monday 21 40: the next half hour, 22 00, is outside waking hours. Tuesday evening is free.
        val task = appointment(monday, at(20), preferredTime = PreferredTime.EVENING)

        val slot = findSlot(inputOf(Now(monday, at(21, 40)), task), task)

        assertNotNull(slot)
        assertEquals(tuesday, slot.date)
        assertWithin(evening, slot.time)
        assertOnGrid(slot.time)
    }

    @Test
    fun `AC-10 the user-adjusted times of day are used for the preferred time`() {
        // The user's morning is 08-10. At Monday 10 10 that morning has passed, so the task goes to Tuesday 08-10.
        // With the default morning (08-12) it would have stayed on Monday.
        val shortMorning = TimeRange(at(8), at(10))
        val settings = UserSettings.DEFAULT.copy(timesOfDay = TimesOfDay.DEFAULT.copy(morning = shortMorning))
        val task = appointment(monday, at(9), preferredTime = PreferredTime.MORNING)

        val slot = findSlot(inputOf(Now(monday, at(10, 10)), task, settings = settings), task)

        assertNotNull(slot)
        assertEquals(tuesday, slot.date)
        assertWithin(shortMorning, slot.time)
    }

    @Test
    fun `AC-10 with no fitting slot in the preferred time of day the task takes the nearest slot at any time`() {
        // Every evening 17-22 is busy, all week. An evening task looked for at Monday 10 10 goes to 10 30 today.
        val evenings = busy(everyDay, at(17), at(22))
        val task = appointment(monday, at(18), preferredTime = PreferredTime.EVENING)

        val slot = findSlot(inputOf(Now(monday, at(10, 10)), task, busy = listOf(evenings)), task)

        assertEquals(Slot(monday, at(10, 30)), slot)
    }

    // ---------------------------------------------------------------- AC-10 preferred time any

    @Test
    fun `AC-10 a task with preferred time any takes the next half hour later today`() {
        // Monday 12 10: nothing in the way, so 12 30 today.
        val task = appointment(monday, at(9), preferredTime = PreferredTime.ANY)

        val slot = findSlot(inputOf(Now(monday, at(12, 10)), task), task)

        assertEquals(Slot(monday, at(12, 30)), slot)
    }

    @Test
    fun `AC-10 a task with preferred time any can go to this evening`() {
        // Monday 18 10: 18 30 today, even though the task was first planned in the morning.
        val task = appointment(monday, at(9), preferredTime = PreferredTime.ANY)

        val slot = findSlot(inputOf(Now(monday, at(18, 10)), task), task)

        assertEquals(Slot(monday, at(18, 30)), slot)
    }

    @Test
    fun `AC-10 a task with preferred time any goes to the start of the next day with room`() {
        // Monday 10 10, but Monday already holds 8 of 8 points. Tuesday is empty: 08 00 Tuesday.
        val task = appointment(monday, at(9), preferredTime = PreferredTime.ANY)

        val slot = findSlot(inputOf(Now(monday, at(10, 10)), task, onCalendar = fullDay(monday)), task)

        assertEquals(Slot(tuesday, at(8)), slot)
    }

    // ---------------------------------------------------------------- AC-10 30-minute grid

    @Test
    fun `AC-10 a new start time after busy time that ends off the grid is rounded up to the next half hour`() {
        // Monday 07 00. Busy 08-10 10, so 10 10 is free but off the grid: the slot is 10 30.
        val morningBusy = busy(setOf(DayOfWeek.MONDAY), at(8), at(10, 10))
        val task = appointment(monday, at(9), preferredTime = PreferredTime.ANY)

        val slot = findSlot(inputOf(Now(monday, at(7)), task, busy = listOf(morningBusy)), task)

        assertEquals(Slot(monday, at(10, 30)), slot)
    }

    @Test
    fun `AC-10 a new start time after a rest that ends off the grid is rounded up to the next half hour`() {
        // Monday 07 00. Busy 08-09 with 25 minutes of rest after, free from 09 25: the slot is 09 30.
        val morningBusy = busy(setOf(DayOfWeek.MONDAY), at(8), at(9), restAfter = 25.minutes)
        val task = appointment(monday, at(9), preferredTime = PreferredTime.ANY)

        val slot = findSlot(inputOf(Now(monday, at(7)), task, busy = listOf(morningBusy)), task)

        assertEquals(Slot(monday, at(9, 30)), slot)
    }

    @Test
    fun `AC-10 a new start time is never before now`() {
        // Monday 10 31: 10 30 has just passed, so the slot is 11 00.
        val task = appointment(monday, at(9), preferredTime = PreferredTime.ANY)

        val slot = findSlot(inputOf(Now(monday, at(10, 31)), task), task)

        assertEquals(Slot(monday, at(11)), slot)
    }

    // ---------------------------------------------------------------- AC-10 open for the day

    @Test
    fun `AC-10 a task open for the day is placed on the nearest day with room and not at a time`() {
        // Monday 22 00, the day has ended. Tuesday holds 8 of 8 points; Wednesday has room.
        val laundry = chore(monday, energy = 2)

        val slot =
            findSlot(
                inputOf(Now(monday, at(22)), laundry, onCalendar = fullDay(monday) + fullDay(tuesday)),
                laundry,
            )

        assertEquals(Slot(wednesday, null), slot)
    }

    @Test
    fun `AC-10 a task open for the day may go to a day that becomes full but not over`() {
        // Worked example: Wednesday has 4 points and 3 tasks; Call the bank (1 point) lands there.
        val bank = chore(monday, energy = 1, doneBy = friday)
        val onCalendar = fullDay(monday) + fullDay(tuesday) + dayHolding(wednesday, energy = 4, count = 3)

        val slot = findSlot(inputOf(Now(monday, at(22)), bank, onCalendar = onCalendar), bank)

        assertEquals(Slot(wednesday, null), slot)
    }

    // ---------------------------------------------------------------- AC-10 fixed time with no time (#11)

    @Test
    fun `AC-10 a fixed-time task with no time is placed on a day and not at a time`() {
        // Owner answer to #11: treated as open for the day. Monday 22 00, the day has ended; Tuesday has room.
        val form = fixedWithoutTime(monday)

        val slot = findSlot(inputOf(Now(monday, at(22)), form), form)

        assertEquals(Slot(tuesday, null), slot)
    }

    // ---------------------------------------------------------------- AC-10 the task's own rest after (#19)

    @Test
    fun `AC-10 the search keeps the task's own rest after free before the next fixed-time task`() {
        // Monday 07 00. A dentist Monday 09 00-09 30. The task takes 30 minutes plus an hour of rest:
        // 08 00 and 08 30 would rest into the dentist, 09 00 is the dentist, so the nearest slot is 09 30.
        val dentist = appointment(monday, at(9))
        val task = appointment(monday, at(9), restAfter = 60.minutes, preferredTime = PreferredTime.ANY)

        val slot = findSlot(inputOf(Now(monday, at(7)), task, onCalendar = listOf(dentist)), task)

        assertEquals(Slot(monday, at(9, 30)), slot)
    }

    // ---------------------------------------------------------------- AC-10 look-ahead and Done by

    @Test
    fun `AC-10 the search finds a slot 10 days ahead within the default look-ahead of 14 days`() {
        // Monday 22 00. Every day from Monday to Wednesday 23 December is full; Thursday 24 December has room.
        val fullDays = (0..9).flatMap { fullDay(monday.plus(it, DateTimeUnit.DAY)) }
        val laundry = chore(monday, energy = 2)

        val slot = findSlot(inputOf(Now(monday, at(22)), laundry, onCalendar = fullDays), laundry)

        assertEquals(Slot(monday.plus(10, DateTimeUnit.DAY), null), slot)
    }

    @Test
    fun `AC-10 the search does not look beyond an adjusted look-ahead`() {
        // Look-ahead set to 3 days. Monday 22 00; every day up to Friday is full, Saturday has room.
        // Saturday is 5 days ahead, beyond the look-ahead, so no slot is found.
        val settings = UserSettings.DEFAULT.copy(lookAheadDays = 3)
        val fullDays = listOf(monday, tuesday, wednesday, thursday, friday).flatMap { fullDay(it) }
        val laundry = chore(monday, energy = 2)

        val slot = findSlot(inputOf(Now(monday, at(22)), laundry, fullDays, settings = settings), laundry)

        assertNull(slot)
    }

    @Test
    fun `AC-10 no slot is found when every day in the look-ahead is full`() {
        // Monday 22 00. Every day for the next 20 days holds 8 of 8 points.
        val fullDays = (0..20).flatMap { fullDay(monday.plus(it, DateTimeUnit.DAY)) }
        val laundry = chore(monday, energy = 2)

        val slot = findSlot(inputOf(Now(monday, at(22)), laundry, onCalendar = fullDays), laundry)

        assertNull(slot)
    }

    @Test
    fun `AC-10 the search finds a slot on the Done by date`() {
        // Call the bank, done by Friday. Monday 22 00; Tuesday to Thursday are full, Friday has room.
        val bank = chore(monday, energy = 1, doneBy = friday)
        val fullDays = listOf(monday, tuesday, wednesday, thursday).flatMap { fullDay(it) }

        val slot = findSlot(inputOf(Now(monday, at(22)), bank, onCalendar = fullDays), bank)

        assertEquals(Slot(friday, null), slot)
    }

    @Test
    fun `AC-10 the search never returns a slot after the Done by date`() {
        // Done by Wednesday. Monday 22 00; Tuesday and Wednesday are full, Thursday has room but is too late.
        val bank = chore(monday, energy = 1, doneBy = wednesday)
        val fullDays = listOf(monday, tuesday, wednesday).flatMap { fullDay(it) }

        val slot = findSlot(inputOf(Now(monday, at(22)), bank, onCalendar = fullDays), bank)

        assertNull(slot)
    }

    @Test
    fun `AC-10 every slot the search returns fits`() {
        // Monday 10 10, school 08-15 with an hour of rest on weekdays, a psychologist Tuesday 16-17.
        val school = busy(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), at(8), at(15), 2, restAfter = 60.minutes)
        val psychologist = appointment(tuesday, at(16), duration = 60.minutes, restAfter = 30.minutes)
        val onCalendar = listOf(psychologist)

        for (preferred in PreferredTime.entries) {
            val task = appointment(monday, at(9), duration = 60.minutes, preferredTime = preferred)
            val input = inputOf(Now(monday, at(10, 10)), task, onCalendar = onCalendar, busy = listOf(school))

            val slot = findSlot(input, task)

            assertNotNull(slot, "no slot for preferred time $preferred")
            assertTrue(fits(input, task, slot), "slot $slot for preferred time $preferred does not fit")
            assertOnGrid(slot.time)
        }
    }
}
