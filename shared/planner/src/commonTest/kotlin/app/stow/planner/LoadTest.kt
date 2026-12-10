package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.UserSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * T-4 day load (AC-7) and load levels (AC-8). Expected values come from spec 001
 * AC-7 and AC-8 and the *Tasks* spec sections "Daily capacity and day load" and
 * "Busy time: school and work":
 *
 * - every planned task counts, Anchored tasks included, and so does the energy
 *   of busy time; busy energy does not count toward the number of tasks;
 * - a paused busy block gives the day its full capacity back;
 * - room left is under 80 % of both limits, full is 80 to 100 % of either,
 *   over is above either limit; each weekday can have its own limits.
 *
 * The week used: Monday 14 to Sunday 20 December 2026, then Tuesday 22 December.
 * Most tests use limits of 10 energy points and 5 tasks, so 80 % is exactly
 * 8 points and 4 tasks.
 */
class LoadTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val friday = LocalDate(2026, 12, 18)
    private val nextTuesday = LocalDate(2026, 12, 22)

    private val tenPointsFiveTasks = DayLimits.everyDay(DayLimit(energy = 10, tasks = 5))
    private val eightPointsSixTasks = DayLimits.everyDay(DayLimit(energy = 8, tasks = 6))

    // ------------------------------------------------------------ scenario helpers

    private var nextId = 0

    /** A movable Household task of the given energy, planned on [date]. */
    private fun chore(
        date: LocalDate,
        energy: Int,
    ): Task =
        Task.create(
            id = TaskId("chore-${nextId++}"),
            title = "Chore",
            date = date,
            type = TaskType.HOUSEHOLD,
            energy = Energy(energy),
        )

    /** A Daily care task (Anchored, energy 1 by type default) on [date]. */
    private fun medicine(date: LocalDate): Task =
        Task.create(
            id = TaskId("medicine-${nextId++}"),
            title = "Medicine",
            date = date,
            type = TaskType.DAILY_CARE,
            time = LocalTime(9, 0),
        )

    private fun Task.occurrence(status: OccurrenceStatus = OccurrenceStatus.PLANNED): Occurrence =
        Occurrence(
            taskId = id,
            date = date,
            time = time,
            status = status,
            waitingSince = if (status == OccurrenceStatus.WAITING) LocalDateTime(date, LocalTime(22, 0)) else null,
        )

    /** School on [days] from 08:00 to 15:00, costing [energy] points, with an hour of rest after. */
    private fun school(
        energy: Int,
        days: Set<DayOfWeek> = setOf(DayOfWeek.TUESDAY),
        pauses: List<ClosedRange<LocalDate>> = emptyList(),
    ): BusyBlock =
        BusyBlock(
            days = days,
            start = LocalTime(8, 0),
            end = LocalTime(15, 0),
            energy = energy,
            restAfter = 60.minutes,
            pauses = pauses,
        )

    private fun loadOf(
        date: LocalDate,
        tasks: List<Task> = emptyList(),
        occurrences: List<Occurrence> = tasks.map { it.occurrence() },
        limits: DayLimits = tenPointsFiveTasks,
        busy: List<BusyBlock> = emptyList(),
    ): DayLoad =
        Planner.dayLoad(
            PlanInput(
                now = Now(monday, LocalTime(7, 0)),
                tasks = tasks,
                occurrences = occurrences,
                limits = limits,
                waking = UserSettings.DEFAULT.wakingHours,
                busy = busy,
                settings = UserSettings.DEFAULT,
            ),
            date,
        )

    /** Planned chores on [date], one per energy value given. */
    private fun choresOn(
        date: LocalDate,
        vararg energies: Int,
    ): List<Task> = energies.map { chore(date, it) }

    // ---------------------------------------------------------------- AC-7

    @Test
    fun `AC-7 an empty day has no energy and no tasks and has room left`() {
        val load = loadOf(tuesday)

        assertEquals(0, load.energy)
        assertEquals(0, load.count)
        assertEquals(LoadLevel.ROOM_LEFT, load.level)
    }

    @Test
    fun `AC-7 a day counts the energy and number of its planned tasks`() {
        // Tuesday: chores of 2, 1 and 3 points.
        val load = loadOf(tuesday, choresOn(tuesday, 2, 1, 3))

        assertEquals(6, load.energy)
        assertEquals(3, load.count)
    }

    @Test
    fun `AC-7 Anchored tasks count toward the day load`() {
        // Tuesday: medicine (Anchored, 1 point) and a 2-point chore.
        val load = loadOf(tuesday, listOf(medicine(tuesday), chore(tuesday, 2)))

        assertEquals(3, load.energy)
        assertEquals(2, load.count)
    }

    @Test
    fun `AC-7 tasks planned on other days do not count`() {
        // Monday: a 3-point chore. Tuesday: a 2-point chore. Wednesday: a 1-point chore.
        val tasks = listOf(chore(monday, 3), chore(tuesday, 2), chore(wednesday, 1))

        val load = loadOf(tuesday, tasks)

        assertEquals(2, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-7 a task already done on the day no longer counts`() {
        val done = chore(tuesday, 3)
        val planned = chore(tuesday, 2)

        val load =
            loadOf(
                tuesday,
                tasks = listOf(done, planned),
                occurrences = listOf(done.occurrence(OccurrenceStatus.DONE), planned.occurrence()),
            )

        assertEquals(2, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-7 a skipped task does not count`() {
        val skipped = chore(tuesday, 3)
        val planned = chore(tuesday, 2)

        val load =
            loadOf(
                tuesday,
                tasks = listOf(skipped, planned),
                occurrences = listOf(skipped.occurrence(OccurrenceStatus.SKIPPED), planned.occurrence()),
            )

        assertEquals(2, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-7 a cancelled task does not count`() {
        val cancelled = chore(tuesday, 3)
        val planned = chore(tuesday, 2)

        val load =
            loadOf(
                tuesday,
                tasks = listOf(cancelled, planned),
                occurrences = listOf(cancelled.occurrence(OccurrenceStatus.CANCELLED), planned.occurrence()),
            )

        assertEquals(2, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-7 a task on the waiting list does not count`() {
        val waiting = chore(tuesday, 3)
        val planned = chore(tuesday, 2)

        val load =
            loadOf(
                tuesday,
                tasks = listOf(waiting, planned),
                occurrences = listOf(waiting.occurrence(OccurrenceStatus.WAITING), planned.occurrence()),
            )

        assertEquals(2, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-7 busy time adds its energy but not a task`() {
        // Tuesday: school costing 4 points, and chores of 2 and 1 points.
        val load = loadOf(tuesday, choresOn(tuesday, 2, 1), busy = listOf(school(energy = 4)))

        assertEquals(7, load.energy)
        assertEquals(2, load.count)
    }

    @Test
    fun `AC-7 busy time alone gives energy and no tasks`() {
        val load = loadOf(tuesday, busy = listOf(school(energy = 4)))

        assertEquals(4, load.energy)
        assertEquals(0, load.count)
    }

    @Test
    fun `AC-7 busy time counts only on its own weekdays`() {
        // School is on Tuesdays only; Wednesday has a 2-point chore.
        val load = loadOf(wednesday, choresOn(wednesday, 2), busy = listOf(school(energy = 4)))

        assertEquals(2, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-7 busy time on several weekdays counts on each of them`() {
        val workWeek = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        val busy = listOf(school(energy = 4, days = workWeek))

        assertEquals(4, loadOf(monday, busy = busy).energy)
        assertEquals(0, loadOf(tuesday, busy = busy).energy)
        assertEquals(4, loadOf(wednesday, busy = busy).energy)
        assertEquals(4, loadOf(friday, busy = busy).energy)
    }

    @Test
    fun `AC-7 two busy blocks on the same day both add their energy`() {
        // Tuesday: school costing 4 points and a treatment session costing 2 points.
        val treatment =
            BusyBlock(
                days = setOf(DayOfWeek.TUESDAY),
                start = LocalTime(16, 0),
                end = LocalTime(17, 0),
                energy = 2,
                restAfter = 30.minutes,
                pauses = emptyList(),
            )

        val load = loadOf(tuesday, busy = listOf(school(energy = 4), treatment))

        assertEquals(6, load.energy)
        assertEquals(0, load.count)
    }

    @Test
    fun `AC-7 paused busy time does not count`() {
        // School is paused for the sick week Monday 14 to Friday 18 December.
        val busy = listOf(school(energy = 4, pauses = listOf(monday..friday)))

        val load = loadOf(tuesday, choresOn(tuesday, 2), busy = busy)

        assertEquals(2, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-7 busy time counts again after its pause ends`() {
        // School paused Monday 14 to Friday 18 December; the next Tuesday is a school day again.
        val busy = listOf(school(energy = 4, pauses = listOf(monday..friday)))

        val load = loadOf(nextTuesday, choresOn(nextTuesday, 2), busy = busy)

        assertEquals(6, load.energy)
        assertEquals(1, load.count)
    }

    // ---------------------------------------------------------------- AC-8
    // Limits 10 points and 5 tasks: 80 % is 8 points and 4 tasks.

    @Test
    fun `AC-8 a day under 80 percent of both limits has room left`() {
        // 7 points (70 %) across 3 tasks (60 %).
        val load = loadOf(tuesday, choresOn(tuesday, 3, 2, 2))

        assertEquals(LoadLevel.ROOM_LEFT, load.level)
    }

    @Test
    fun `AC-8 a day at exactly 80 percent of the energy limit is full`() {
        // 8 points (80 %) across 3 tasks (60 %).
        val load = loadOf(tuesday, choresOn(tuesday, 3, 3, 2))

        assertEquals(LoadLevel.FULL, load.level)
    }

    @Test
    fun `AC-8 a day at exactly 80 percent of the task limit is full even with little energy`() {
        // 4 points (40 %) across 4 tasks (80 %).
        val load = loadOf(tuesday, choresOn(tuesday, 1, 1, 1, 1))

        assertEquals(LoadLevel.FULL, load.level)
    }

    @Test
    fun `AC-8 a day exactly at the energy limit is full and not over`() {
        // School 4 points plus chores of 3 and 3: 10 points (100 %) across 2 tasks.
        val load = loadOf(tuesday, choresOn(tuesday, 3, 3), busy = listOf(school(energy = 4)))

        assertEquals(10, load.energy)
        assertEquals(LoadLevel.FULL, load.level)
    }

    @Test
    fun `AC-8 a day exactly at the task limit is full and not over`() {
        // 5 points (50 %) across 5 tasks (100 %).
        val load = loadOf(tuesday, choresOn(tuesday, 1, 1, 1, 1, 1))

        assertEquals(LoadLevel.FULL, load.level)
    }

    @Test
    fun `AC-8 a day above the energy limit is over`() {
        // School 5 points plus chores of 3 and 3: 11 points (110 %) across 2 tasks (40 %).
        val load = loadOf(tuesday, choresOn(tuesday, 3, 3), busy = listOf(school(energy = 5)))

        assertEquals(11, load.energy)
        assertEquals(LoadLevel.OVER, load.level)
    }

    @Test
    fun `AC-8 a day above the task limit is over even with little energy`() {
        // 6 points (60 %) across 6 tasks (120 %).
        val load = loadOf(tuesday, choresOn(tuesday, 1, 1, 1, 1, 1, 1))

        assertEquals(LoadLevel.OVER, load.level)
    }

    @Test
    fun `AC-8 busy time alone can make a day over`() {
        // A long work day costing 11 points, no tasks.
        val load = loadOf(tuesday, busy = listOf(school(energy = 11)))

        assertEquals(LoadLevel.OVER, load.level)
    }

    @Test
    fun `AC-8 Tuesday with 8 points across 5 tasks is full for a user with 8 points and 6 tasks`() {
        // Worked example "pushing a hard afternoon": Tuesday is full, with 8 points across 5 tasks.
        val load = loadOf(tuesday, choresOn(tuesday, 2, 2, 2, 1, 1), limits = eightPointsSixTasks)

        assertEquals(8, load.energy)
        assertEquals(5, load.count)
        assertEquals(LoadLevel.FULL, load.level)
    }

    @Test
    fun `AC-8 the same load is over on a work day with lower limits and has room left on another day`() {
        // Monday is a work day with 4 points and 3 tasks; Tuesday has 8 points and 6 tasks.
        // Both days get chores of 3, 2 and 1: 6 points across 3 tasks.
        val limits =
            DayLimits(
                DayOfWeek.entries.associateWith {
                    if (it == DayOfWeek.MONDAY) DayLimit(energy = 4, tasks = 3) else DayLimit(energy = 8, tasks = 6)
                },
            )
        val tasks = choresOn(monday, 3, 2, 1) + choresOn(tuesday, 3, 2, 1)

        assertEquals(LoadLevel.OVER, loadOf(monday, tasks, limits = limits).level)
        assertEquals(LoadLevel.ROOM_LEFT, loadOf(tuesday, tasks, limits = limits).level)
    }
}
