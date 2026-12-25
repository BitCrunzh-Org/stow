package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.MissedTasks
import app.stow.domain.MissedTasks.END_OF_DAY
import app.stow.domain.MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY
import app.stow.domain.MissedTasks.SAME_DAY
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceOverrides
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
 * Slice 003 T-45: when a missed fixed-time task that can move is re-planned
 * follows the user's setting for missed tasks (spec 001 AC-11, spec 003 AC-41a;
 * *Tasks* "When a task is re-planned").
 *
 * Expected domain API: `enum class MissedTasks { END_OF_DAY,
 * END_OF_DAY_EXCEPT_DUE_TODAY, SAME_DAY }` and `UserSettings.missedTasks`, by
 * default END_OF_DAY_EXCEPT_DUE_TODAY.
 *
 * Unless a test says otherwise: the call is on Monday 14 December 2026 at 10:00
 * and takes 30 minutes, the wait is 30 minutes and the day ends at 22:00. So with
 * "The same day" the call is due at 11:00, else at 22:00.
 *
 * Where it goes then: later today if it is re-planned the same day and a time fits
 * ([SameDaySlotTest]), else to a later day ([MissedTimeTest]).
 */
class MissedTasksTest {
    private val sunday = LocalDate(2026, 12, 13)
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ) = LocalTime(hour, minute)

    @Suppress("LongParameterList") // one parameter per task field the tests vary
    private fun call(
        on: LocalDate = monday,
        doneBy: LocalDate? = null,
        duration: Duration = 30.minutes,
        anchored: Boolean = false,
        autoMoveOff: Boolean = false,
        time: LocalTime = at(10),
    ): Task =
        Task.create(
            id = TaskId("call"),
            title = "Call the bank",
            date = on,
            type = TaskType.OTHER,
            timeMode = TimeMode.FIXED_TIME,
            time = time,
            duration = duration,
            anchored = anchored,
            doneBy = doneBy,
            autoMoveOff = autoMoveOff,
        )

    private fun Task.planned(): Occurrence = Occurrence(id, date, time)

    private fun choosing(choice: MissedTasks): UserSettings = UserSettings.DEFAULT.copy(missedTasks = choice)

    private fun scenario(
        settings: UserSettings,
        now: Now,
        task: Task,
        occurrence: Occurrence = task.planned(),
    ): PlanScenario {
        val scenario = PlanScenario(now, DayLimit(energy = 8, tasks = 6), settings)
        scenario.series(task, listOf(occurrence))
        return scenario
    }

    private fun isDue(
        settings: UserSettings,
        now: Now,
        task: Task,
        occurrence: Occurrence = task.planned(),
    ): Boolean = checkDue(scenario(settings, now, task, occurrence).input()).toReplan == listOf(occurrence)

    /** Due on Monday at [time] and not a minute before. */
    private fun assertDueFrom(
        time: LocalTime,
        settings: UserSettings,
        task: Task,
        occurrence: Occurrence = task.planned(),
    ) {
        val before = (time.toSecondOfDay() / 60 - 1).let { at(it / 60, it % 60) }
        assertFalse(isDue(settings, Now(monday, before), task, occurrence), "$before with $settings")
        assertTrue(isDue(settings, Now(monday, time), task, occurrence), "$time with $settings")
    }

    // ---- At the end of the day ---------------------------------------------------------

    @Test
    fun `AC-11 at the end of the day a missed call is due when the day ends and not before`() {
        assertDueFrom(at(22), choosing(END_OF_DAY), call())
    }

    @Test
    fun `AC-11 at the end of the day a call that must be done today waits for the end of the day too`() {
        assertDueFrom(at(22), choosing(END_OF_DAY), call(doneBy = monday))
    }

    @Test
    fun `AC-11 the day ends with that weekday's own waking hours`() {
        val range = TimeRange(at(8), at(22))
        val shortMonday =
            WakingHours(DayOfWeek.entries.associateWith { range } + (DayOfWeek.MONDAY to TimeRange(at(8), at(18))))

        listOf(END_OF_DAY, END_OF_DAY_EXCEPT_DUE_TODAY).forEach {
            assertDueFrom(at(18), choosing(it).copy(wakingHours = shortMonday), call())
        }
    }

    @Test
    fun `AC-11 neither the wait nor the duration nor a postponed reminder makes it due before the day ends`() {
        val long = call(duration = 90.minutes)
        val postponed = long.planned().copy(postponedTo = at(12))

        listOf(END_OF_DAY, END_OF_DAY_EXCEPT_DUE_TODAY).forEach {
            assertDueFrom(at(22), choosing(it).copy(gracePeriod = Duration.ZERO), long, postponed)
        }
    }

    @Test
    fun `AC-11 a call of an earlier day is due whatever is chosen as its day has ended`() {
        MissedTasks.entries.forEach {
            assertTrue(isDue(choosing(it), Now(monday, at(8)), call(on = sunday)), "$it")
        }
    }

    @Test
    fun `AC-11 a call moves to the next day at its time when the day ends`() {
        listOf(END_OF_DAY, END_OF_DAY_EXCEPT_DUE_TODAY).forEach { choice ->
            assertEquals(emptyList(), scenario(choosing(choice), Now(monday, at(21, 59)), call()).result().moves)

            val move = scenario(choosing(choice), Now(monday, at(22)), call()).result().moves.single()
            assertEquals(Slot(tuesday, at(10)), move.to, "$choice")
            assertEquals(MoveReason.Automatic, move.reason)
        }
    }

    @Test
    fun `AC-11 AC-18a at the end of the day a call that must be done today expires undone`() {
        val scenario = scenario(choosing(END_OF_DAY), Now(monday, at(22)), call(doneBy = monday))

        assertEquals(
            OccurrenceStatus.EXPIRED,
            scenario
                .result()
                .occurrences
                .single()
                .status,
        )
    }

    // ---- The default: except those that must be done today -----------------------------

    @Test
    fun `AC-11 by default a call without a Done by date or with a later one waits for the end of the day`() {
        listOf(null, tuesday).forEach { assertDueFrom(at(22), UserSettings.DEFAULT, call(doneBy = it)) }
    }

    @Test
    fun `AC-11 by default a call that must be done today is due when the wait after it has passed`() {
        assertDueFrom(at(11), UserSettings.DEFAULT, call(doneBy = monday))
    }

    @Test
    fun `AC-11 by default a call that no longer has to be done today waits for the end of the day`() {
        // "Only this time" it is planned as if it had no Done by date (spec 002 AC-15, #57).
        val task = call(doneBy = monday)

        assertDueFrom(at(22), UserSettings.DEFAULT, task, task.planned().copy(ignoresDoneBy = true))
    }

    @Test
    fun `AC-11 AC-10 a call missed at 10 that must be done today gets the nearest later time today`() {
        listOf(END_OF_DAY_EXCEPT_DUE_TODAY, SAME_DAY).forEach { choice ->
            val result = scenario(choosing(choice), Now(monday, at(11)), call(doneBy = monday)).result()

            val move = result.moves.single()
            assertEquals(Slot(monday, at(11, 30)), move.to, "$choice")
            assertEquals(MoveReason.Automatic, move.reason)
            assertEquals(OccurrenceStatus.PLANNED, result.occurrences.single().status)
        }
    }

    @Test
    fun `AC-11 AC-10 a call that must be done today goes to the afternoon when the morning is over`() {
        val result =
            scenario(UserSettings.DEFAULT, Now(monday, at(12)), call(doneBy = monday, time = at(11))).result()

        assertEquals(Slot(monday, at(12, 30)), result.moves.single().to)
    }

    @Test
    fun `AC-11 AC-18 a call that must be done today stays on today and moves no more when nothing fits`() {
        // Monday at 21:00 for a call at 19:00: it needs 90 minutes, so there is no room before 22:00.
        val task = call(doneBy = monday, time = at(19), duration = 90.minutes)
        var occurrence = task.planned()

        listOf(at(21), at(21, 10), at(21, 20), at(21, 30)).forEach { time ->
            val result = scenario(UserSettings.DEFAULT, Now(monday, time), task, occurrence).result()
            assertEquals(emptyList(), result.moves, "at $time")
            occurrence = result.occurrences.single()
        }

        assertEquals(task.planned(), occurrence, "it stays where it is, which does not count as a move")
    }

    // ---- The same day ------------------------------------------------------------------

    @Test
    fun `AC-11 the same day the wait counts from the end of the task`() {
        assertDueFrom(at(11), choosing(SAME_DAY), call())
        assertDueFrom(at(12), choosing(SAME_DAY), call(duration = 90.minutes))
    }

    @Test
    fun `AC-11 the duration changed for this time counts`() {
        val changed = OccurrenceOverrides(duration = 90.minutes)

        assertDueFrom(at(12), choosing(SAME_DAY), call(), call().planned().copy(overrides = changed))
        val today = call(doneBy = monday)
        assertDueFrom(at(12), UserSettings.DEFAULT, today, today.planned().copy(overrides = changed))
    }

    @Test
    fun `AC-11 a postponed reminder counts as the time and the duration still comes after it`() {
        val task = call(duration = 45.minutes)

        assertDueFrom(at(13, 15), choosing(SAME_DAY), task, task.planned().copy(postponedTo = at(12)))
    }

    @Test
    fun `AC-11 the wait can be 0 so the task is due when it should have been finished`() {
        assertDueFrom(at(10, 30), choosing(SAME_DAY).copy(gracePeriod = Duration.ZERO), call())
        val today = call(doneBy = monday)
        assertDueFrom(at(10, 30), UserSettings.DEFAULT.copy(gracePeriod = Duration.ZERO), today)
    }

    @Test
    fun `AC-11 AC-10 the same day a call without a Done by date is planned again at once for later today`() {
        val move = scenario(choosing(SAME_DAY), Now(monday, at(11)), call()).result().moves.single()

        assertEquals(Slot(monday, at(11, 30)), move.to)
    }

    @Test
    fun `AC-11 AC-10 the same day a call without a Done by date goes to the next day if today is taken`() {
        val scenario = scenario(choosing(SAME_DAY), Now(monday, at(11)), call())
        scenario.busy(BusyBlock(setOf(DayOfWeek.MONDAY), at(11), at(22), energy = 0))

        val move = scenario.result().moves.single()

        assertEquals(Slot(tuesday, at(10)), move.to)
    }

    // ---- Not over when the day ends ----------------------------------------------------

    @Test
    fun `AC-11 a call at 21 45 has not passed before it is over at 22 15`() {
        listOf(END_OF_DAY, END_OF_DAY_EXCEPT_DUE_TODAY).forEach { choice ->
            assertDueFrom(at(22, 15), choosing(choice), call(time = at(21, 45)))
        }
        // The wait comes after that when it is re-planned the same day.
        assertDueFrom(at(22, 45), choosing(SAME_DAY), call(time = at(21, 45)))
    }

    @Test
    fun `AC-11 a call that is over exactly when the day ends has passed then`() {
        assertDueFrom(at(22), choosing(END_OF_DAY), call(time = at(21, 30)))
    }

    @Test
    fun `AC-11 the postponed time and the duration changed for this time count for when it is over`() {
        val postponed = call().planned().copy(postponedTo = at(21, 50))
        assertDueFrom(at(22, 20), choosing(END_OF_DAY), call(), postponed)

        val longer = call(time = at(21)).planned().copy(overrides = OccurrenceOverrides(duration = 90.minutes))
        assertDueFrom(at(22, 30), choosing(END_OF_DAY), call(time = at(21)), longer)
    }

    @Test
    fun `AC-11 a call that is over after midnight has passed then`() {
        val task = call(time = at(23, 45))

        assertFalse(isDue(choosing(END_OF_DAY), Now(monday, at(23, 59)), task))
        assertFalse(isDue(choosing(END_OF_DAY), Now(tuesday, at(0, 14)), task))
        assertTrue(isDue(choosing(END_OF_DAY), Now(tuesday, at(0, 15)), task))
    }

    @Test
    fun `AC-11 AC-10 a call at 21 45 moves when it is over and only to a later day`() {
        val task = call(time = at(21, 45))
        assertEquals(emptyList(), scenario(choosing(END_OF_DAY), Now(monday, at(22, 14)), task).result().moves)

        val move = scenario(choosing(END_OF_DAY), Now(monday, at(22, 15)), task).result().moves.single()

        // Tuesday 21:45 would run past 22:00, so the nearest evening time that fits.
        assertEquals(Slot(tuesday, at(21, 30)), move.to)
    }

    @Test
    fun `AC-11 AC-14 a call at 21 45 with auto-move off is marked Not moved when it is over`() {
        val task = call(time = at(21, 45), autoMoveOff = true)
        val marks =
            listOf(at(22), at(22, 14), at(22, 15)).map { time ->
                checkDue(scenario(choosing(END_OF_DAY), Now(monday, time), task).input()).occurrences.single().notMoved
            }

        assertEquals(listOf(false, false, true), marks)
    }

    // ---- With all three ----------------------------------------------------------------

    @Test
    fun `AC-11 the slot and the energy count on the day until it is re-planned`() {
        mapOf(END_OF_DAY to at(21, 59), END_OF_DAY_EXCEPT_DUE_TODAY to at(21, 59), SAME_DAY to at(10, 59))
            .forEach { (choice, time) ->
                val input = scenario(choosing(choice), Now(monday, time), call()).input()
                val after = input.copy(occurrences = Planner.replan(input).occurrences)

                assertEquals(1, Planner.dayLoad(after, monday).count, "$choice")
                assertEquals(1, Planner.dayLoad(after, monday).energy, "$choice")
                assertFalse(fits(after, call(), Slot(monday, at(10))), "$choice")
            }
    }

    @Test
    fun `AC-14 a call with auto-move off is marked Not moved when it would have been re-planned`() {
        val moments =
            listOf(
                Triple(END_OF_DAY, call(), at(22)),
                Triple(END_OF_DAY_EXCEPT_DUE_TODAY, call(), at(22)),
                Triple(END_OF_DAY_EXCEPT_DUE_TODAY, call(doneBy = monday), at(11)),
                Triple(SAME_DAY, call(), at(11)),
            )

        moments.forEach { (choice, task, moment) ->
            val offForTask = choosing(choice) to task.copy(autoMoveOff = true)
            val offForUser = choosing(choice).copy(autoMove = false) to task
            listOf(offForTask, offForUser).forEach { (settings, call) ->
                val before = at(moment.hour - 1, 59)
                val marks =
                    listOf(before, moment).map { time ->
                        val check = checkDue(scenario(settings, Now(monday, time), call).input())
                        assertEquals(emptyList(), check.toReplan, "$choice at $time")
                        check.occurrences.single().notMoved
                    }
                assertEquals(listOf(false, true), marks, "$choice, done by ${task.doneBy}")
            }
        }
    }

    @Test
    fun `AC-13 an Anchored call never moves and is Missed when its day ends whatever is chosen`() {
        MissedTasks.entries.forEach { choice ->
            listOf(null, monday).forEach { doneBy ->
                val task = call(doneBy = doneBy, anchored = true)
                val statuses =
                    listOf(at(11), at(21, 59), at(22)).map { time ->
                        val result = scenario(choosing(choice), Now(monday, time), task).result()
                        assertEquals(emptyList(), result.moves, "$choice at $time")
                        result.occurrences
                            .single()
                            .also { assertEquals(Slot(monday, at(10)), Slot(it.date, it.time)) }
                            .status
                    }
                val planned = OccurrenceStatus.PLANNED
                assertEquals(listOf(planned, planned, OccurrenceStatus.MISSED), statuses, "$choice")
            }
        }
    }

    @Test
    fun `AC-12 a task open for the day waits for the end of the day whatever is chosen`() {
        MissedTasks.entries.forEach { choice ->
            val due =
                listOf(at(21, 59), at(22)).map { time ->
                    val scenario = PlanScenario(Now(monday, time), DayLimit(8, 6), choosing(choice))
                    scenario.chore("Laundry", monday)
                    checkDue(scenario.input()).toReplan.size
                }
            assertEquals(listOf(0, 1), due, "$choice")
        }
    }
}
