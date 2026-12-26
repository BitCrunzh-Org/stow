package app.stow.planner

import app.stow.domain.DayLimit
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
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 003 T-42 (AC-39a): "the wait before Stow re-plans an undone task starts
 * again when the tick is taken back, so the task does not jump on to another
 * place at once".
 *
 * Rule: for the user's grace period (60 minutes here) after `Occurrence.takenBackAt`
 * the planner does not re-plan the occurrence, whether it is Planned (fixed time
 * or open for the day, today or an earlier day) or Waiting. The rules it had
 * before also still hold: a task open for today stays until the day ends. After
 * that the planner treats it like any other. The user has "The same day" for missed
 * tasks (spec 001 AC-11) unless a test says otherwise; the call takes 30 minutes.
 */
class TakenBackTest {
    private val sunday = LocalDate(2026, 12, 13)
    private val monday = LocalDate(2026, 12, 14)
    private val anHour = sameDaySettings.copy(gracePeriod = 60.minutes)
    private val roomy = DayLimit(energy = 20, tasks = 10)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ) = LocalTime(hour, minute)

    private fun bank(repeat: RepeatRule = RepeatRule.None) =
        Task.create(
            id = TaskId("bank"),
            title = "Phone the bank",
            date = sunday,
            type = TaskType.OTHER,
            timeMode = TimeMode.FIXED_TIME,
            time = at(9),
            repeat = repeat,
        )

    private fun laundry(anchored: Boolean = false) =
        Task.create(
            id = TaskId("laundry"),
            title = "Laundry",
            date = sunday,
            type = TaskType.OTHER,
            anchored = anchored,
        )

    /** [this] task on [on], with the tick taken back at [back] on Monday. */
    private fun Task.takenBack(
        on: LocalDate,
        back: LocalTime,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        waitingSince: LocalDateTime? = null,
    ) = Occurrence(id, on, time, status, waitingSince = waitingSince, takenBackAt = LocalDateTime(monday, back))

    /** The planner's result at [now] on Monday for one task. */
    private fun replan(
        task: Task,
        now: LocalTime,
        vararg occurrences: Occurrence,
        settings: UserSettings = anHour,
    ): PlanResult {
        val scenario = PlanScenario(Now(monday, now), roomy, settings)
        scenario.series(task, occurrences.toList())
        return scenario.result()
    }

    private fun assertStays(
        occurrence: Occurrence,
        result: PlanResult,
    ) {
        assertEquals(listOf(occurrence), result.occurrences)
        assertEquals(emptyList(), result.moves)
    }

    @Test
    fun `AC-39a a 9 o'clock task taken back at 14 is not moved until 15`() {
        val call = bank().takenBack(monday, at(14))

        assertStays(call, replan(bank(), at(14), call))
        assertStays(call, replan(bank(), at(14, 59), call))

        val moved = replan(bank(), at(15), call)
        assertEquals(1, moved.moves.size)
        assertEquals(MoveReason.Automatic, moved.moves.single().reason)
        assertNotEquals(Slot(call.date, call.time), moved.occurrences.single().let { Slot(it.date, it.time) })
    }

    @Test
    fun `AC-39a the wait is the user's own grace period`() {
        val call = bank().takenBack(monday, at(14))
        val thirtyMinutes = anHour.copy(gracePeriod = 30.minutes)

        assertStays(call, replan(bank(), at(14, 29), call, settings = thirtyMinutes))
        assertEquals(1, replan(bank(), at(14, 30), call, settings = thirtyMinutes).moves.size)
    }

    @Test
    fun `AC-39a a tick taken back before the time or a postponed reminder shortens no wait`() {
        val early = bank().takenBack(monday, at(8, 30))
        assertStays(early, replan(bank(), at(10, 29), early))
        assertEquals(1, replan(bank(), at(10, 30), early).moves.size)

        val postponed = bank().takenBack(monday, at(9, 30)).copy(postponedTo = at(13))
        assertStays(postponed, replan(bank(), at(14, 29), postponed))
    }

    @Test
    fun `AC-39a AC-41a a call taken back stays until the day ends when missed tasks wait for that`() {
        val call = bank().takenBack(monday, at(14))
        val late = bank().takenBack(monday, at(21, 45))

        listOf(MissedTasks.END_OF_DAY, MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY).forEach { choice ->
            val settings = UserSettings.DEFAULT.copy(missedTasks = choice)
            assertStays(call, replan(bank(), at(14, 30), call, settings = settings))
            assertStays(call, replan(bank(), at(21, 59), call, settings = settings))
            assertEquals(1, replan(bank(), at(22), call, settings = settings).moves.size, "$choice")
            assertStays(late, replan(bank(), at(22, 14), late, settings = settings))
            assertEquals(1, replan(bank(), at(22, 15), late, settings = settings).moves.size, "$choice")
        }
    }

    @Test
    fun `AC-39a a task open for today stays today until the day ends`() {
        val wash = laundry().takenBack(monday, at(14))

        assertStays(wash, replan(laundry(), at(15), wash))
        assertStays(wash, replan(laundry(), at(21, 59), wash))
        assertEquals(1, replan(laundry(), at(22), wash).moves.size)
    }

    @Test
    fun `AC-39a a task open for today taken back at 21 45 stays until 22 45`() {
        val wash = laundry().takenBack(monday, at(21, 45))

        assertStays(wash, replan(laundry(), at(22, 44), wash))
        assertEquals(1, replan(laundry(), at(22, 45), wash).moves.size)
    }

    @Test
    fun `AC-39a a task of an earlier day stays there for the wait and is re-planned after it`() {
        for (task in listOf(bank(), laundry())) {
            val yesterday = task.takenBack(sunday, at(14))

            assertStays(yesterday, replan(task, at(14), yesterday))
            assertStays(yesterday, replan(task, at(14, 59), yesterday))
            assertEquals(1, replan(task, at(15), yesterday).moves.size, task.title)
        }
    }

    @Test
    fun `AC-39a an Anchored task of an earlier day is missed at once and never moved`() {
        val task = laundry(anchored = true)
        val yesterday = task.takenBack(sunday, at(14))

        assertStays(yesterday.copy(status = OccurrenceStatus.MISSED), replan(task, at(14), yesterday))
    }

    @Test
    fun `AC-39a a waiting task taken back is on the waiting list for the wait also when there is room`() {
        val since = LocalDateTime(sunday, at(22))
        val waiting = laundry().takenBack(sunday, at(14), OccurrenceStatus.WAITING, since)

        assertStays(waiting, replan(laundry(), at(14), waiting))
        assertStays(waiting, replan(laundry(), at(14, 59), waiting))
        assertEquals(OccurrenceStatus.PLANNED, replan(laundry(), at(15), waiting).occurrences.single().status)
    }

    @Test
    fun `AC-39a yesterday's time of a daily task is never put on the day of today's`() {
        // Not two on Monday: Sunday's stays on Sunday for the wait, and is then cancelled as the next has arrived.
        val daily = bank(RepeatRule.Daily)
        val yesterday = daily.takenBack(sunday, at(8, 30))
        val today = Occurrence(daily.id, monday, daily.time)

        assertEquals(listOf(yesterday, today), replan(daily, at(8, 30), yesterday, today).occurrences)

        val after = replan(daily, at(9, 30), yesterday, today)
        assertEquals(listOf(OccurrenceStatus.CANCELLED, OccurrenceStatus.PLANNED), after.occurrences.map { it.status })
        assertEquals(listOf(sunday, monday), after.occurrences.map { it.date })
        assertEquals(MoveReason.NextRepeatArrived, after.moves.single().reason)
    }

    @Test
    fun `AC-39a a task taken back counts in the day's load again`() {
        val scenario = PlanScenario(Now(monday, at(14)), roomy)
        scenario.series(laundry(), listOf(laundry().takenBack(monday, at(14))))

        val load = Planner.dayLoad(scenario.input(), monday)

        assertEquals(1, load.count)
    }
}
