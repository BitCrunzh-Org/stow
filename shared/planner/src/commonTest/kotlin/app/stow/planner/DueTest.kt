package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.TimeRange
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * T-6 due for re-planning (AC-11 to AC-14). Expected values come from spec 001
 * AC-11 to AC-14, the *Tasks* spec sections "When a task is re-planned", "What is
 * moved" and "Task status and repetition" (rule 3), and the *Views* spec "Postpone":
 *
 * - with "The same day" for missed tasks, which the tests here have unless they say
 *   otherwise, a movable fixed-time task is re-planned once the grace period (30
 *   minutes by default) has passed after its time and duration (30 minutes for the
 *   tasks here) without it being marked done; postponing the reminder counts as still
 *   on, so the last postponed time counts as its time. The other two choices are in
 *   [MissedTasksTest];
 * - a movable task open for the day stays on its day until the day ends (end of
 *   waking hours, 22:00 by default), then is re-planned;
 * - a task is moved only when it is still Planned, its slot or day has passed, it
 *   can move (not Anchored), and auto-move is on both as the user's default and
 *   for that task;
 * - Anchored tasks never move: they become Missed at the end of their day and
 *   stay on it; a missed Anchored occurrence is never added to a later day;
 * - tasks with auto-move off stay on their day, marked "Not moved".
 *
 * Expected API (Due.kt, package app.stow.planner), as plan.md assigns
 * "which occurrences need re-planning at now" to Due.kt:
 *
 *     internal data class DueCheck(
 *         val occurrences: List<Occurrence>, // every input occurrence, same order, none added or removed;
 *                                            // Anchored ones whose day ended undone are MISSED, auto-move-off
 *                                            // ones whose slot or day passed have notMoved = true; every
 *                                            // date and time unchanged
 *         val toReplan: List<Occurrence>,    // the occurrences due for re-planning, exactly as in the input
 *     )
 *     internal fun checkDue(input: PlanInput): DueCheck
 *
 * Expected domain addition (Occurrence.kt, package app.stow.domain), not named in plan.md:
 *
 *     val postponedTo: LocalTime? = null     // last time the reminder was postponed to, null if never
 *
 * The days used: Monday 14 to Sunday 20 December 2026. Limits are 8 energy points
 * and 6 tasks per day, as in the *Tasks* worked examples; they play no part here.
 */
class DueTest {
    private val sunday = LocalDate(2026, 12, 13)
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val friday = LocalDate(2026, 12, 18)

    private val eightPointsSixTasks = DayLimits.everyDay(DayLimit(energy = 8, tasks = 6))

    // ------------------------------------------------------------ scenario helpers

    private var nextId = 0

    private fun at(
        hour: Int,
        minute: Int = 0,
    ): LocalTime = LocalTime(hour, minute)

    /** A movable fixed-time task (type Other, energy 1) at [time] on [date]. */
    private fun movableFixed(
        date: LocalDate,
        time: LocalTime,
        autoMoveOff: Boolean = false,
    ): Task =
        Task.create(
            id = TaskId("fixed-${nextId++}"),
            title = "Phone the bank",
            date = date,
            type = TaskType.OTHER,
            timeMode = TimeMode.FIXED_TIME,
            time = time,
            autoMoveOff = autoMoveOff,
        )

    /** A movable Household task, open for the day (energy 2 by type), on [date]. */
    private fun chore(
        date: LocalDate,
        autoMoveOff: Boolean = false,
    ): Task =
        Task.create(
            id = TaskId("chore-${nextId++}"),
            title = "Laundry",
            date = date,
            type = TaskType.HOUSEHOLD,
            autoMoveOff = autoMoveOff,
        )

    /** Daily care medicine: Anchored, fixed time, energy 1, daily, by type. */
    private fun medicine(
        date: LocalDate,
        time: LocalTime,
        autoMoveOff: Boolean = false,
    ): Task =
        Task.create(
            id = TaskId("medicine-${nextId++}"),
            title = "Medicine",
            date = date,
            type = TaskType.DAILY_CARE,
            time = time,
            autoMoveOff = autoMoveOff,
        )

    /** A Birthday: Anchored and open for the day, by type. */
    private fun birthday(date: LocalDate): Task =
        Task.create(
            id = TaskId("birthday-${nextId++}"),
            title = "Mum's birthday",
            date = date,
            type = TaskType.BIRTHDAY,
        )

    /** A Household task the user made Anchored (AC-3), open for the day. */
    private fun anchoredChore(date: LocalDate): Task =
        Task.create(
            id = TaskId("anchored-chore-${nextId++}"),
            title = "Water the plants",
            date = date,
            type = TaskType.HOUSEHOLD,
            anchored = true,
        )

    private fun Task.occurrence(
        on: LocalDate = date,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        postponedTo: LocalTime? = null,
    ): Occurrence = Occurrence(taskId = id, date = on, time = time, status = status, postponedTo = postponedTo)

    private fun settingsWith(
        grace: Duration = 30.minutes,
        autoMove: Boolean = true,
        waking: WakingHours = UserSettings.DEFAULT.wakingHours,
    ): UserSettings = sameDaySettings.copy(gracePeriod = grace, autoMove = autoMove, wakingHours = waking)

    private fun inputOf(
        now: Now,
        tasks: List<Task>,
        occurrences: List<Occurrence> = tasks.map { it.occurrence() },
        settings: UserSettings = sameDaySettings,
    ): PlanInput =
        PlanInput(
            now = now,
            tasks = tasks,
            occurrences = occurrences,
            limits = eightPointsSixTasks,
            waking = settings.wakingHours,
            busy = emptyList(),
            settings = settings,
        )

    private fun check(
        now: Now,
        vararg tasks: Task,
        settings: UserSettings = sameDaySettings,
    ): DueCheck = checkDue(inputOf(now, tasks.toList(), settings = settings))

    private fun check(
        now: Now,
        occurrences: List<Occurrence>,
        tasks: List<Task>,
        settings: UserSettings = sameDaySettings,
    ): DueCheck = checkDue(inputOf(now, tasks, occurrences, settings))

    private fun DueCheck.isDue(task: Task): Boolean = toReplan.any { it.taskId == task.id }

    private fun DueCheck.resultFor(task: Task): Occurrence = occurrences.single { it.taskId == task.id }

    private fun assertStaysPut(
        original: Occurrence,
        result: Occurrence,
    ) {
        assertEquals(original.date, result.date, "it stays on its day")
        assertEquals(original.time, result.time, "it keeps its time")
        assertEquals(original.moveCount, result.moveCount, "it is not counted as moved")
    }

    // ------------------------------------------------------------ AC-11 fixed-time grace period

    @Test
    fun `AC-11 a movable task at 10 taking 30 min with 30 min grace is not due at 10 59`() {
        // Monday, phone the bank at 10:00, not done. It should be done at 10:30 and grace
        // is 30 minutes, so at 10:59 it waits.
        val bank = movableFixed(monday, at(10))

        val result = check(Now(monday, at(10, 59)), bank)

        assertFalse(result.isDue(bank))
        assertEquals(OccurrenceStatus.PLANNED, result.resultFor(bank).status)
    }

    @Test
    fun `AC-11 a movable task at 10 taking 30 min with 30 min grace is due at 11 01 when still undone`() {
        val bank = movableFixed(monday, at(10))

        val result = check(Now(monday, at(11, 1)), bank)

        assertTrue(result.isDue(bank))
    }

    @Test
    fun `AC-11 a movable task is not due before its time`() {
        val bank = movableFixed(monday, at(14))

        val result = check(Now(monday, at(9)), bank)

        assertFalse(result.isDue(bank))
    }

    @Test
    fun `AC-11 the grace period is the user setting`() {
        // Grace set to 15 minutes: a 10:00 task of 30 minutes is due at 10:46 and not at 10:44.
        val bank = movableFixed(monday, at(10))
        val fifteenMinutes = settingsWith(grace = 15.minutes)

        assertFalse(check(Now(monday, at(10, 44)), bank, settings = fifteenMinutes).isDue(bank))
        assertTrue(check(Now(monday, at(10, 46)), bank, settings = fifteenMinutes).isDue(bank))
    }

    @Test
    fun `AC-11 a longer grace period from the user setting keeps the task waiting longer`() {
        // Grace set to 120 minutes: a 10:00 task is still not due at 11:30.
        val bank = movableFixed(monday, at(10))

        val result = check(Now(monday, at(11, 30)), bank, settings = settingsWith(grace = 120.minutes))

        assertFalse(result.isDue(bank))
    }

    @Test
    fun `AC-11 a movable fixed-time task left undone on an earlier day is due`() {
        // Sunday at 15:00, never marked done. Now it is Monday morning.
        val bank = movableFixed(sunday, at(15))

        val result = check(Now(monday, at(8, 30)), bank)

        assertTrue(result.isDue(bank))
    }

    @Test
    fun `AC-11 a fixed-time task whose grace runs past the end of its day is due the next morning`() {
        // Sunday at 21:30, 30 minutes long, with 30 min grace would end at 22:30. By Monday 08:00 it has passed.
        val bank = movableFixed(sunday, at(21, 30))

        val result = check(Now(monday, at(8)), bank)

        assertTrue(result.isDue(bank))
    }

    @Test
    fun `AC-11 a movable task on a later day is not due`() {
        val bank = movableFixed(tuesday, at(10))

        val result = check(Now(monday, at(23)), bank)

        assertFalse(result.isDue(bank))
    }

    @Test
    fun `AC-11 a done occurrence is never due`() {
        val bank = movableFixed(monday, at(10))
        val done = bank.occurrence(status = OccurrenceStatus.DONE)

        val result = check(Now(monday, at(15)), listOf(done), listOf(bank))

        assertFalse(result.isDue(bank))
        assertEquals(done, result.resultFor(bank))
    }

    @Test
    fun `AC-11 only Planned occurrences are due - skipped cancelled waiting and missed ones are not`() {
        val notPlanned =
            listOf(
                OccurrenceStatus.DONE,
                OccurrenceStatus.SKIPPED,
                OccurrenceStatus.MOVED,
                OccurrenceStatus.CANCELLED,
                OccurrenceStatus.WAITING,
                OccurrenceStatus.MISSED,
            )
        for (status in notPlanned) {
            val bank = movableFixed(monday, at(10))
            val occurrence = bank.occurrence(status = status)

            val result = check(Now(monday, at(15)), listOf(occurrence), listOf(bank))

            assertFalse(result.isDue(bank), "a $status occurrence is not re-planned")
            assertEquals(occurrence, result.resultFor(bank), "a $status occurrence is left as it is")
        }
    }

    @Test
    fun `AC-11 the due occurrence is handed over unchanged for placing`() {
        // Checking what is due does not itself move anything; placing is the planner's next step.
        val bank = movableFixed(monday, at(10))
        val planned = bank.occurrence()

        val result = check(Now(monday, at(12)), listOf(planned), listOf(bank))

        assertEquals(listOf(planned), result.toReplan)
        assertEquals(listOf(planned), result.occurrences)
    }

    @Test
    fun `AC-11 a postponed reminder counts as the time the grace period is worked out from`() {
        // 10:00 task, reminder postponed to 10:30, so done at 11:00. Grace now runs to 11:30, so at 11:15 it waits.
        val bank = movableFixed(monday, at(10))
        val postponed = bank.occurrence(postponedTo = at(10, 30))

        val result = check(Now(monday, at(11, 15)), listOf(postponed), listOf(bank))

        assertFalse(result.isDue(bank))
    }

    @Test
    fun `AC-11 a postponed task is due once the grace after the postponed time has passed`() {
        val bank = movableFixed(monday, at(10))
        val postponed = bank.occurrence(postponedTo = at(10, 30))

        val result = check(Now(monday, at(11, 31)), listOf(postponed), listOf(bank))

        assertTrue(result.isDue(bank))
    }

    @Test
    fun `AC-11 a reminder postponed to a later time keeps the task off the re-plan list until then plus grace`() {
        // 10:00 task, postponed by 1 hour to 11:00, and again until 13:00 (the last postponed time).
        // It would be done at 13:30 and grace runs to 14:00: not due at 13:45, due at 14:01.
        val bank = movableFixed(monday, at(10))
        val postponed = bank.occurrence(postponedTo = at(13))

        assertFalse(check(Now(monday, at(13, 45)), listOf(postponed), listOf(bank)).isDue(bank))
        assertTrue(check(Now(monday, at(14, 1)), listOf(postponed), listOf(bank)).isDue(bank))
    }

    // ------------------------------------------------------------ AC-12 open for the day

    @Test
    fun `AC-12 a movable task open for the day stays on today until the day ends`() {
        // Laundry on Monday, open for the day. At 21:59 the day (08-22) has not ended.
        val laundry = chore(monday)

        val result = check(Now(monday, at(21, 59)), laundry)

        assertFalse(result.isDue(laundry))
        assertStaysPut(laundry.occurrence(), result.resultFor(laundry))
        assertEquals(OccurrenceStatus.PLANNED, result.resultFor(laundry).status)
    }

    @Test
    fun `AC-12 a movable task open for the day has no grace period and is not due in the afternoon`() {
        // Open-for-the-day tasks have no time, so no grace period applies before the day ends.
        val laundry = chore(monday)

        val result = check(Now(monday, at(15)), laundry)

        assertFalse(result.isDue(laundry))
    }

    @Test
    fun `AC-12 a movable task open for the day is due when the day ends at 22`() {
        val laundry = chore(monday)

        val result = check(Now(monday, at(22)), laundry)

        assertTrue(result.isDue(laundry))
    }

    @Test
    fun `AC-12 a movable task open for the day left on an earlier day is due`() {
        // Sunday's laundry was never done. Now it is Monday at 01:00, before Monday's waking hours.
        val laundry = chore(sunday)

        val result = check(Now(monday, at(1)), laundry)

        assertTrue(result.isDue(laundry))
    }

    @Test
    fun `AC-12 the day ends at the end of that weekday own waking hours`() {
        // Friday waking hours 08-23 instead of 08-22. At 22:30 on Friday the laundry still waits.
        val laundry = chore(friday)
        val lateFriday =
            WakingHours(
                DayOfWeek.entries.associateWith {
                    if (it == DayOfWeek.FRIDAY) TimeRange(at(8), at(23)) else TimeRange(at(8), at(22))
                },
            )
        val settings = settingsWith(waking = lateFriday)

        assertFalse(check(Now(friday, at(22, 30)), laundry, settings = settings).isDue(laundry))
        assertTrue(check(Now(friday, at(23)), laundry, settings = settings).isDue(laundry))
    }

    @Test
    fun `AC-12 a movable task open for the day on a later day is not due`() {
        val laundry = chore(tuesday)

        val result = check(Now(monday, at(23)), laundry)

        assertFalse(result.isDue(laundry))
    }

    // ------------------------------------------------------------ AC-13 Anchored never moves

    @Test
    fun `AC-13 an Anchored fixed-time task is never due for re-planning after its grace period`() {
        // Medicine at 09:00, Anchored. At 12:00 the grace has long passed, but it does not move.
        val pills = medicine(monday, at(9))

        val result = check(Now(monday, at(12)), pills)

        assertFalse(result.isDue(pills))
        assertStaysPut(pills.occurrence(), result.resultFor(pills))
    }

    @Test
    fun `AC-13 an Anchored task stays Planned until its day ends`() {
        // Missed is set at the end of the day, not when the grace period passes.
        val pills = medicine(monday, at(9))

        val result = check(Now(monday, at(21, 59)), pills)

        assertEquals(OccurrenceStatus.PLANNED, result.resultFor(pills).status)
    }

    @Test
    fun `AC-13 an Anchored fixed-time task left undone becomes Missed when its day ends and stays on its day`() {
        val pills = medicine(monday, at(9))

        val result = check(Now(monday, at(22)), pills)

        val missed = result.resultFor(pills)
        assertEquals(OccurrenceStatus.MISSED, missed.status)
        assertStaysPut(pills.occurrence(), missed)
        assertFalse(result.isDue(pills))
    }

    @Test
    fun `AC-13 an Anchored task open for the day becomes Missed when its day ends and stays on its day`() {
        // Mum's birthday on Monday, open for the day, not marked done.
        val mumsBirthday = birthday(monday)

        val result = check(Now(monday, at(22)), mumsBirthday)

        val missed = result.resultFor(mumsBirthday)
        assertEquals(OccurrenceStatus.MISSED, missed.status)
        assertStaysPut(mumsBirthday.occurrence(), missed)
        assertFalse(result.isDue(mumsBirthday))
    }

    @Test
    fun `AC-13 a Household task made Anchored becomes Missed and is not re-planned`() {
        val plants = anchoredChore(monday)

        val result = check(Now(monday, at(22, 30)), plants)

        assertEquals(OccurrenceStatus.MISSED, result.resultFor(plants).status)
        assertStaysPut(plants.occurrence(), result.resultFor(plants))
        assertFalse(result.isDue(plants))
    }

    @Test
    fun `AC-13 an Anchored task left Planned on an earlier day becomes Missed on that day`() {
        // Sunday's medicine at 09:00 was never marked. Now it is Tuesday.
        val pills = medicine(sunday, at(9))

        val result = check(Now(tuesday, at(10)), pills)

        val missed = result.resultFor(pills)
        assertEquals(OccurrenceStatus.MISSED, missed.status)
        assertEquals(sunday, missed.date)
        assertEquals(at(9), missed.time)
    }

    @Test
    fun `AC-13 a done Anchored task does not become Missed`() {
        val pills = medicine(monday, at(9))
        val done = pills.occurrence(status = OccurrenceStatus.DONE)

        val result = check(Now(monday, at(22)), listOf(done), listOf(pills))

        assertEquals(done, result.resultFor(pills))
    }

    @Test
    fun `AC-13 a skipped Anchored task does not become Missed`() {
        val pills = medicine(monday, at(9))
        val skipped = pills.occurrence(status = OccurrenceStatus.SKIPPED)

        val result = check(Now(monday, at(22)), listOf(skipped), listOf(pills))

        assertEquals(skipped, result.resultFor(pills))
    }

    @Test
    fun `AC-13 a missed dose yesterday is not added to today`() {
        // Daily medicine at 09:00. Monday's dose is Missed; Tuesday's dose is Planned as usual.
        // On Tuesday there is still exactly one dose, at 09:00, and Monday's stays on Monday.
        val pills = medicine(monday, at(9))
        val mondayDose = pills.occurrence(on = monday, status = OccurrenceStatus.MISSED)
        val tuesdayDose = pills.occurrence(on = tuesday)

        val result = check(Now(tuesday, at(8)), listOf(mondayDose, tuesdayDose), listOf(pills))

        assertEquals(listOf(mondayDose, tuesdayDose), result.occurrences)
        assertEquals(1, result.occurrences.count { it.date == tuesday })
        assertTrue(result.toReplan.isEmpty())
    }

    @Test
    fun `AC-13 a missed Anchored task is never re-planned on any later day`() {
        // Monday's medicine is Missed. Checked each day for the rest of the week, it stays on Monday.
        val pills = medicine(monday, at(9))
        val mondayDose = pills.occurrence(status = OccurrenceStatus.MISSED)

        for (day in listOf(tuesday, wednesday, friday)) {
            for (time in listOf(at(1), at(8), at(12), at(22), at(23, 59))) {
                val result = check(Now(day, time), listOf(mondayDose), listOf(pills))

                assertEquals(listOf(mondayDose), result.occurrences, "on $day at $time")
                assertTrue(result.toReplan.isEmpty(), "on $day at $time")
            }
        }
    }

    @Test
    fun `AC-13 an Anchored task never moves at any time from its slot to days later`() {
        // A sweep over Monday to Friday, every half hour: the Anchored medicine never leaves its slot,
        // whether its own auto-move is on or off and whether the user's auto-move is on or off.
        val days = listOf(monday, tuesday, wednesday, friday)
        val times = (0 until 48).map { LocalTime(it / 2, (it % 2) * 30) }
        val autoMoveCases = listOf(false to true, false to false, true to true, true to false)
        val nows = days.flatMap { day -> times.map { Now(day, it) } }
        for ((taskAutoMoveOff, userAutoMove) in autoMoveCases) {
            val pills = medicine(monday, at(9), autoMoveOff = taskAutoMoveOff)
            val dose = pills.occurrence()
            val settings = settingsWith(autoMove = userAutoMove)
            for (now in nows) {
                val result = check(now, listOf(dose), listOf(pills), settings)
                val label = "at $now, task auto-move off $taskAutoMoveOff, user auto-move $userAutoMove"

                assertFalse(result.isDue(pills), label)
                assertEquals(1, result.occurrences.size, label)
                assertStaysPut(dose, result.resultFor(pills))
            }
        }
    }

    @Test
    fun `AC-13 an Anchored task with auto-move off becomes Missed at the end of its day`() {
        // "Anchored tasks become Missed at the end of the day" holds whatever the auto-move setting.
        val pills = medicine(monday, at(9), autoMoveOff = true)

        val result = check(Now(monday, at(22)), pills)

        assertEquals(OccurrenceStatus.MISSED, result.resultFor(pills).status)
        assertFalse(result.isDue(pills))
    }

    @Test
    fun `AC-13 Anchored and movable tasks on the same day - only the movable one is re-planned`() {
        val pills = medicine(monday, at(9))
        val laundry = chore(monday)
        val bank = movableFixed(monday, at(10))

        val result = check(Now(monday, at(22)), pills, laundry, bank)

        assertEquals(setOf(laundry.id, bank.id), result.toReplan.map { it.taskId }.toSet())
        assertEquals(OccurrenceStatus.MISSED, result.resultFor(pills).status)
        assertStaysPut(pills.occurrence(), result.resultFor(pills))
    }

    @Test
    fun `AC-13 checking again keeps a Missed Anchored task Missed on its day`() {
        val pills = medicine(monday, at(9))
        val first = check(Now(monday, at(22)), pills)

        val second = check(Now(tuesday, at(9)), first.occurrences, listOf(pills))

        assertEquals(first.occurrences, second.occurrences)
        assertTrue(second.toReplan.isEmpty())
    }

    // ------------------------------------------------------------ AC-14 auto-move off

    @Test
    fun `AC-14 a fixed-time task with its own auto-move off is not moved and is marked Not moved`() {
        val bank = movableFixed(monday, at(10), autoMoveOff = true)

        val result = check(Now(monday, at(12)), bank)

        assertFalse(result.isDue(bank))
        assertTrue(result.resultFor(bank).notMoved, "marked Not moved")
        assertStaysPut(bank.occurrence(), result.resultFor(bank))
    }

    @Test
    fun `AC-14 a task open for the day with its own auto-move off stays on its day marked Not moved`() {
        val laundry = chore(monday, autoMoveOff = true)

        val result = check(Now(monday, at(22)), laundry)

        assertFalse(result.isDue(laundry))
        assertTrue(result.resultFor(laundry).notMoved, "marked Not moved")
        assertStaysPut(laundry.occurrence(), result.resultFor(laundry))
    }

    @Test
    fun `AC-14 with the user auto-move setting off a passed fixed-time task stays put marked Not moved`() {
        val bank = movableFixed(monday, at(10))

        val result = check(Now(monday, at(12)), bank, settings = settingsWith(autoMove = false))

        assertFalse(result.isDue(bank))
        assertTrue(result.resultFor(bank).notMoved, "marked Not moved")
        assertStaysPut(bank.occurrence(), result.resultFor(bank))
    }

    @Test
    fun `AC-14 with the user auto-move setting off a task open for the day stays put marked Not moved`() {
        val laundry = chore(monday)

        val result = check(Now(monday, at(22)), laundry, settings = settingsWith(autoMove = false))

        assertFalse(result.isDue(laundry))
        assertTrue(result.resultFor(laundry).notMoved, "marked Not moved")
        assertStaysPut(laundry.occurrence(), result.resultFor(laundry))
    }

    @Test
    fun `AC-14 a task with auto-move off is not marked Not moved before its slot has passed`() {
        // The mark is for a task that would have moved. Before then nothing happens to it.
        val bank = movableFixed(monday, at(10), autoMoveOff = true)
        val laundry = chore(monday, autoMoveOff = true)

        val result = check(Now(monday, at(10, 30)), bank, laundry)

        assertFalse(result.resultFor(bank).notMoved)
        assertFalse(result.resultFor(laundry).notMoved)
    }

    @Test
    fun `AC-14 a task with auto-move off on an earlier day stays on that day marked Not moved`() {
        val laundry = chore(sunday, autoMoveOff = true)

        val result = check(Now(tuesday, at(9)), laundry)

        assertFalse(result.isDue(laundry))
        assertEquals(sunday, result.resultFor(laundry).date)
        assertTrue(result.resultFor(laundry).notMoved)
    }

    @Test
    fun `AC-14 auto-move off on one task does not stop another task from being re-planned`() {
        val stays = chore(monday, autoMoveOff = true)
        val moves = chore(monday)

        val result = check(Now(monday, at(22)), stays, moves)

        assertFalse(result.isDue(stays))
        assertTrue(result.isDue(moves))
        assertFalse(result.resultFor(moves).notMoved, "a task that will move is not marked Not moved")
    }

    @Test
    fun `AC-14 an occurrence marked Not moved is still not re-planned when checked again`() {
        val laundry = chore(monday, autoMoveOff = true)
        val first = check(Now(monday, at(22)), laundry)

        val second = check(Now(tuesday, at(9)), first.occurrences, listOf(laundry))

        assertFalse(second.isDue(laundry))
        assertEquals(first.occurrences, second.occurrences)
    }

    // ------------------------------------------------------------ all of AC-11 to AC-14

    @Test
    fun `AC-11 to AC-14 checking what is due never adds removes or reorders occurrences`() {
        val pills = medicine(monday, at(9))
        val laundry = chore(monday)
        val bank = movableFixed(monday, at(10), autoMoveOff = true)
        val tomorrow = chore(tuesday)
        val tasks = listOf(pills, laundry, bank, tomorrow)
        val occurrences = tasks.map { it.occurrence() }

        val result = check(Now(monday, at(22, 15)), occurrences, tasks)

        assertEquals(occurrences.map { it.taskId to it.date }, result.occurrences.map { it.taskId to it.date })
        assertEquals(occurrences.map { it.time }, result.occurrences.map { it.time })
    }

    @Test
    fun `AC-11 to AC-14 the same input always gives the same answer`() {
        val tasks = listOf(medicine(monday, at(9)), chore(monday), movableFixed(monday, at(10)))
        val input = inputOf(Now(monday, at(22)), tasks)

        assertEquals(checkDue(input), checkDue(input))
    }
}
