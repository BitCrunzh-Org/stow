package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.CancelNearNextRepeat
import app.stow.domain.DayLimit
import app.stow.domain.MissedTasks
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.RepeatRule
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 003 T-45: where a missed fixed-time task goes when it is re-planned the
 * same day (spec 001 AC-10 as changed by the owner on 2026-12-25, with AC-9,
 * AC-11, AC-16 and AC-19; spec 003 AC-41a). It first takes the nearest fitting
 * slot later today, on the 30-minute grid and strictly after now: in its own
 * time of day if that has one, else at any time. If nothing fits later today,
 * one with Done by today stays where it is until the day ends, which is not a
 * move; any other goes to a later day by the rule in [MissedTimeTest]. A time
 * later today is allowed however near the task's next repeat is; only a move to
 * another day can be cancelled for that (AC-19).
 * When it is re-planned is in [MissedTasksTest].
 *
 * Unless a test says otherwise the user has "The same day" for missed tasks with
 * a wait of 30 minutes, and it is Monday 14 December 2026 at 11:00, when the
 * wait after the call at 10:00 (30 minutes) ends. The day is 08:00 to 22:00,
 * morning 08-12, afternoon 12-17, evening 17-22; 8 points and 6 tasks a day.
 */
class SameDaySlotTest {
    private val sunday = LocalDate(2026, 12, 13)
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val saturday = LocalDate(2026, 12, 19)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ) = LocalTime(hour, minute)

    private fun scenario(
        now: LocalTime = at(11),
        on: LocalDate = monday,
        settings: UserSettings = sameDaySettings,
        limit: DayLimit = DayLimit(energy = 8, tasks = 6),
    ) = PlanScenario(Now(on, now), limit, settings)

    /** Busy on Mondays from [start] to [end]. */
    private fun busyMonday(
        start: LocalTime,
        end: LocalTime,
        restAfter: Duration = Duration.ZERO,
    ) = BusyBlock(setOf(DayOfWeek.MONDAY), start, end, 0, restAfter)

    private fun PlanScenario.call(
        on: LocalDate = monday,
        time: LocalTime = at(10),
        doneBy: LocalDate? = null,
        priority: Priority = Priority.NORMAL,
    ): TaskId = fixedChore("Call the bank", on, time, priority = priority, doneBy = doneBy)

    private fun PlanResult.slotOf(id: TaskId): Slot = Replanned(occurrences).planned(id).let { Slot(it.date, it.time) }

    // ---- The nearest slot later today --------------------------------------------------

    @Test
    fun `AC-10 a call re-planned the same day gets the nearest grid time after now`() {
        val nowAndNext =
            mapOf(
                at(11) to at(11, 30),
                at(11, 15) to at(11, 30),
                // 11:30 is now, not after it.
                at(11, 30) to at(12),
                at(13, 40) to at(14),
            )

        nowAndNext.forEach { (now, next) ->
            val scenario = scenario(now)
            val call = scenario.call()

            val result = scenario.result()

            val move = Move(call, Slot(monday, at(10)), Slot(monday, next), MoveReason.Automatic, Actor.PLANNER)
            assertEquals(listOf(move), result.moves, "at $now")
            assertEquals(Slot(monday, next), result.slotOf(call), "at $now")
            assertEquals(1, result.occurrences.single().moveCount, "at $now")
        }
    }

    @Test
    fun `AC-10 a call that can also be done another day is still first planned later today`() {
        val scenario = scenario()
        val call = scenario.call(doneBy = tuesday)

        assertEquals(Slot(monday, at(11, 30)), scenario.result().slotOf(call))
    }

    @Test
    fun `AC-10 the same day a time in its own time of day goes before a nearer one outside it`() {
        // This user is up from 06:00. A task at 06:00 belongs to the morning, 08-12 (the nearest time of day). It is
        // 07:00, so 07:30 is nearer, but 08:00 is in the morning.
        val fromSix = sameDaySettings.copy(wakingHours = WakingHours.everyDay(TimeRange(at(6), at(22))))
        val scenario = scenario(now = at(7), settings = fromSix)
        val call = scenario.call(time = at(6))

        assertEquals(Slot(monday, at(8)), scenario.result().slotOf(call))

        val busyMorning = scenario(now = at(7), settings = fromSix)
        busyMorning.busy(busyMonday(at(8), at(12)))
        busyMorning.call(time = at(6))
        assertEquals(Slot(monday, at(7, 30)), busyMorning.result().slotOf(call), "the morning is busy, so any time")
    }

    @Test
    fun `AC-10 the same day a morning task takes the afternoon or evening today before tomorrow morning`() {
        listOf(at(12), at(17)).forEach { busyUntil ->
            val scenario = scenario()
            scenario.busy(busyMonday(at(11), busyUntil))
            val call = scenario.call()

            assertEquals(Slot(monday, busyUntil), scenario.result().slotOf(call))
        }
    }

    // ---- Busy time, other tasks and the day's room --------------------------------------

    @Test
    fun `AC-10 AC-9 the same day it goes round busy time and other tasks and the rest after them`() {
        // Busy until 13:00 with 30 minutes of rest; the dentist is at 14:00 for 60 minutes with 30 minutes of rest.
        // The call takes 30 minutes and needs 30 minutes of rest, which the time from 13:30 to 14:00 has no room for.
        val scenario = scenario()
        scenario.busy(busyMonday(at(11), at(13), restAfter = 30.minutes))
        val dentist =
            Task.create(
                id = TaskId("Dentist"),
                title = "Dentist",
                date = monday,
                type = TaskType.APPOINTMENT,
                time = at(14),
                duration = 60.minutes,
                restAfter = 30.minutes,
            )
        scenario.series(dentist, listOf(Occurrence(dentist.id, monday, at(14))))
        val task =
            Task.create(
                id = TaskId("Call the bank"),
                title = "Call the bank",
                date = monday,
                type = TaskType.OTHER,
                timeMode = TimeMode.FIXED_TIME,
                time = at(10),
                duration = 30.minutes,
                restAfter = 30.minutes,
            )
        val call = scenario.series(task, listOf(Occurrence(task.id, monday, at(10))))

        val result = scenario.result()

        assertEquals(Slot(monday, at(15, 30)), result.slotOf(call))
        assertEquals(listOf(call), result.moves.map { it.taskId }, "the dentist stays")
    }

    @Test
    fun `AC-10 AC-9 the task does not take room from itself on a day it fills`() {
        // Monday holds 4 tasks and 4 points with the call, which is exactly the limit.
        val scenario = scenario(limit = DayLimit(energy = 4, tasks = 4))
        scenario.anchoredTasks("Monday", monday, count = 3)
        val call = scenario.call()

        val result = scenario.result()

        assertEquals(Slot(monday, at(11, 30)), result.slotOf(call))
        val load = Planner.dayLoad(scenario.input().copy(occurrences = result.occurrences), monday)
        assertEquals(4 to 4, load.energy to load.count, "it counts once on Monday")
    }

    @Test
    fun `AC-10 AC-15 several tasks missed at once get different times today in placement order`() {
        // Both already count on Monday, which has room for exactly these two.
        val scenario = scenario(limit = DayLimit(energy = 2, tasks = 2))
        val letter = scenario.fixedChore("Post the letter", monday, at(9), priority = Priority.LOW)
        val call = scenario.call(priority = Priority.HIGH)

        val result = scenario.result()

        assertEquals(listOf(call, letter), result.moves.map { it.taskId })
        assertEquals(Slot(monday, at(11, 30)), result.slotOf(call))
        assertEquals(Slot(monday, at(12)), result.slotOf(letter))
    }

    @Test
    fun `AC-10 a task missed again after it was moved to later today is moved again`() {
        val scenario = scenario()
        val call = scenario.call()
        var input = scenario.input()

        fun runAt(time: LocalTime): PlanResult {
            input = input.copy(now = Now(monday, time))
            return Planner.replan(input).also { input = input.copy(occurrences = it.occurrences) }
        }

        // At 11:30 it is over at 12:00 and its wait at 12:30; at 13:00 at 14:00; and so on.
        val times =
            listOf(
                Triple(at(10, 59), at(11), at(11, 30)),
                Triple(at(12, 29), at(12, 30), at(13)),
                Triple(at(13, 59), at(14), at(14, 30)),
            )
        times.forEachIndexed { index, (justBefore, run, next) ->
            assertEquals(emptyList(), runAt(justBefore).moves, "at $justBefore")

            val result = runAt(run)
            assertEquals(Slot(monday, next), result.slotOf(call), "at $run")
            assertEquals(index + 1, result.occurrences.single().moveCount, "at $run")
        }
    }

    // ---- Nothing fits later today -------------------------------------------------------

    @Test
    fun `AC-10 a call goes to tomorrow at its time when nothing is free later today`() {
        listOf(null, tuesday).forEach { doneBy ->
            val scenario = scenario()
            scenario.busy(busyMonday(at(11), at(22)))
            val call = scenario.call(doneBy = doneBy)

            assertEquals(Slot(tuesday, at(10)), scenario.result().slotOf(call), "done by $doneBy")
        }
    }

    @Test
    fun `AC-10 a call at 21 00 whose wait ends with the day goes to tomorrow evening`() {
        val scenario = scenario(now = at(22))
        val call = scenario.call(time = at(21))

        assertEquals(Slot(tuesday, at(21)), scenario.result().slotOf(call))
    }

    @Test
    fun `AC-10 AC-11 a call of yesterday is placed by the rule for later days`() {
        // The server was down on Sunday evening. Monday is a later day, and 10:00 on it is still to come.
        val scenario = scenario(now = at(8))
        val call = scenario.call(on = sunday)

        assertEquals(Slot(monday, at(10)), scenario.result().slotOf(call))
    }

    @Test
    fun `AC-10 a call that must be done today stays without a move when nothing is free until something is`() {
        // It has moved twice before, so a third move would ask whether to keep it.
        listOf(MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY, MissedTasks.SAME_DAY).forEach { choice ->
            val scenario = scenario(settings = UserSettings.DEFAULT.copy(missedTasks = choice))
            scenario.busy(busyMonday(at(11), at(22)))
            val call = scenario.call(doneBy = monday)
            val planned = scenario.input()
            val input = planned.copy(occurrences = planned.occurrences.map { it.copy(moveCount = 2) })

            listOf(at(11), at(11, 30), at(21, 59)).forEach { time ->
                val result = Planner.replan(input.copy(now = Now(monday, time)))
                assertEquals(PlanResult(input.occurrences, emptyList(), emptyList()), result, "$choice at $time")
            }

            val freed = Planner.replan(input.copy(now = Now(monday, at(13)), busy = emptyList()))
            assertEquals(Slot(monday, at(13, 30)), freed.slotOf(call), "$choice when the busy time is gone")

            val ended = Planner.replan(input.copy(now = Now(monday, at(22))))
            assertEquals(OccurrenceStatus.EXPIRED, ended.occurrences.single().status, "$choice when the day ends")
        }
    }

    // ---- Making room (AC-16) ------------------------------------------------------------

    @Test
    fun `AC-10 AC-16 a High task moves nothing aside on today`() {
        // The only free time later today, 15:00-15:30, holds a Low task that could be moved.
        val expected = mapOf(null to Slot(tuesday, at(10)), monday to Slot(monday, at(10)))

        expected.forEach { (doneBy, slot) ->
            val scenario = scenario()
            scenario.busy(busyMonday(at(11), at(15)))
            scenario.busy(busyMonday(at(15, 30), at(22)))
            val photos = scenario.fixedChore("Sort old photos", monday, at(15), priority = Priority.LOW)
            val call = scenario.call(priority = Priority.HIGH, doneBy = doneBy)

            val result = scenario.result()

            assertEquals(Slot(monday, at(15)), result.slotOf(photos), "done by $doneBy")
            assertEquals(slot, result.slotOf(call), "done by $doneBy")
            assertEquals(emptyList(), result.moves.filter { it.taskId == photos }, "done by $doneBy")
        }
    }

    // ---- Cancel near next repeat (AC-19) --------------------------------------------------

    private val vacuuming = TaskId("Vacuuming")

    /** Vacuuming on Saturdays at 10:00, now at 10:00 on [day] and missed there, with the next one on Saturday 19. */
    private fun PlanScenario.vacuumingMissedOn(
        day: LocalDate,
        cancelNear: CancelNearNextRepeat = CancelNearNextRepeat.Days(2),
        doneBy: LocalDate? = null,
    ) {
        val task =
            Task.create(
                id = vacuuming,
                title = "Vacuuming",
                date = LocalDate(2026, 12, 12),
                type = TaskType.HOUSEHOLD,
                timeMode = TimeMode.FIXED_TIME,
                time = at(10),
                duration = 30.minutes,
                repeat = RepeatRule.Weekdays(setOf(DayOfWeek.SATURDAY)),
                cancelNearNextRepeat = cancelNear,
                doneBy = doneBy,
            )
        series(task, listOf(Occurrence(vacuuming, day, at(10)), Occurrence(vacuuming, saturday, at(10))))
    }

    /** A walk every day at 13:00 for 30 minutes, missed on Monday, with the next one on Tuesday. */
    private fun PlanScenario.dailyWalk(): TaskId {
        val task =
            Task.create(
                id = TaskId("Walk"),
                title = "Walk",
                date = monday,
                type = TaskType.OTHER,
                timeMode = TimeMode.FIXED_TIME,
                time = at(13),
                duration = 30.minutes,
                repeat = RepeatRule.Daily,
            )
        return series(task, listOf(Occurrence(task.id, monday, at(13)), Occurrence(task.id, tuesday, at(13))))
    }

    @Test
    fun `AC-10 AC-19 a repeating task gets a time later today 3 days before its next repeat`() {
        val scenario = scenario(on = wednesday)
        scenario.vacuumingMissedOn(wednesday)

        val move = scenario.result().moves.single()

        assertEquals(Slot(wednesday, at(11, 30)), move.to)
    }

    @Test
    fun `AC-10 AC-19 a repeating task is cancelled when nothing is free today and the later days are near its next`() {
        val scenario = scenario(on = wednesday)
        scenario.busy(BusyBlock(setOf(DayOfWeek.WEDNESDAY), at(11), at(22), 0))
        scenario.vacuumingMissedOn(wednesday)

        val move = scenario.result().moves.single()

        assertEquals(MoveTarget.Cancelled to MoveReason.NearNextRepeat(saturday), move.to to move.reason)
    }

    @Test
    fun `AC-10 AC-19 a repeating task gets a time later today even when today is near its next repeat`() {
        // Thursday is 2 days before Saturday. Friday would be too near, but a time later today is always allowed.
        val scenario = scenario(on = thursday)
        scenario.vacuumingMissedOn(thursday)

        val move = scenario.result().moves.single()

        assertEquals(Slot(thursday, at(11, 30)), move.to)
    }

    @Test
    fun `AC-10 AC-19 by default a repeating task done by today gets a time later today near its next repeat`() {
        val scenario = scenario(on = thursday, settings = UserSettings.DEFAULT)
        scenario.vacuumingMissedOn(thursday, doneBy = thursday)

        val move = scenario.result().moves.single()

        assertEquals(Slot(thursday, at(11, 30)), move.to)
    }

    @Test
    fun `AC-10 AC-19 a daily task gets a time later today though its next repeat is tomorrow`() {
        // The walk is over at 13:30 and its wait at 14:00.
        val scenario = scenario(now = at(14))
        val walk = scenario.dailyWalk()

        val move = Move(walk, Slot(monday, at(13)), Slot(monday, at(14, 30)), MoveReason.Automatic, Actor.PLANNER)
        assertEquals(listOf(move), scenario.result().moves)
    }

    @Test
    fun `AC-10 AC-19 a daily task is cancelled when nothing is free later today`() {
        val scenario = scenario(now = at(14))
        scenario.busy(busyMonday(at(14), at(22)))
        scenario.dailyWalk()

        val move = scenario.result().moves.single()

        assertEquals(MoveTarget.Cancelled to MoveReason.NearNextRepeat(tuesday), move.to to move.reason)
    }

    @Test
    fun `AC-10 AC-19 with cancel near next repeat off a time later today is used the day before the next repeat`() {
        val friday = LocalDate(2026, 12, 18)
        val scenario = scenario(on = friday)
        scenario.vacuumingMissedOn(friday, CancelNearNextRepeat.Off)

        val move = scenario.result().moves.single()

        assertEquals(Slot(friday, at(11, 30)), move.to)
    }
}
