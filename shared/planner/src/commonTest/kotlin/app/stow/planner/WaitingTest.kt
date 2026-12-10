package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.CancelNearNextRepeat
import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.UserSettings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-8 waiting list (AC-17). Expected values come from spec 001 AC-17 and the
 * *Tasks* spec section "Waiting list":
 *
 * - an occurrence with no fitting slot within the look-ahead (14 days by
 *   default) goes to the waiting list instead of overloading a day: status
 *   Waiting, with the time it started waiting;
 * - waiting occurrences are tried again, in the AC-15 order, every time room
 *   appears: an occurrence done, skipped or cancelled, capacity raised, or busy
 *   time paused;
 * - a repeating occurrence still waiting when its next repeat arrives is cancelled.
 *
 * Expected API (Planner.kt, as in plan.md):
 *
 *     fun Planner.replan(input: PlanInput): PlanResult
 *
 * The planner is pure and has no "room appeared" event, so these tests expect
 * that every [Planner.replan] call tries the Waiting occurrences in its input
 * again; the caller runs it when room appears (a later slice).
 *
 * Only statuses, dates and the waiting time are asserted. The date a Waiting
 * occurrence keeps while it waits, and whether going to or leaving the
 * waiting list counts as a move, are not stated by the spec and not asserted.
 *
 * The days: Monday 14 December 2026 onward. Each day holds 8 energy points and
 * 4 tasks; a "full" day holds 4 Anchored tasks, which can never be moved or
 * moved aside. The look-ahead from Tuesday 15 runs to Tuesday 29 December.
 */
class WaitingTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val sunday = LocalDate(2026, 12, 20)
    private val nextMonday = LocalDate(2026, 12, 21)

    /** The last day of the 14-day look-ahead from Tuesday 15 December. */
    private val lastLookAheadDay = LocalDate(2026, 12, 29)

    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))
    private val tuesdayMorning = Now(tuesday, LocalTime(10, 0))
    private val mondayEvening = LocalDateTime(monday, LocalTime(22, 0))

    private val eightPointsFourTasks = DayLimit(energy = 8, tasks = 4)

    /** Default settings with cancel near next repeat off, so AC-19 plays no part. */
    private val noCancelNearRepeat = UserSettings.DEFAULT.copy(cancelNearNextRepeatDays = null)

    private fun scenario(now: Now): PlanScenario = PlanScenario(now, eightPointsFourTasks, noCancelNearRepeat)

    /** Every day from [from] to [to], both included, holds [count] Anchored tasks. */
    private fun PlanScenario.anchoredEveryDay(
        from: LocalDate,
        to: LocalDate,
        count: Int = 4,
    ) {
        generateSequence(from) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= to }
            .forEach { anchoredTasks("Anchored on $it", it, count) }
    }

    /**
     * Tuesday 10:00. Every day from today to the end of the look-ahead is full,
     * except Thursday, which holds 3 Anchored tasks and [onThursday].
     * "Sort old photos" (Low) has waited since Monday evening.
     */
    private fun waitingPhotosAndThursday(onThursday: PlanScenario.() -> Unit): Pair<PlanScenario, TaskId> {
        val scenario = scenario(tuesdayMorning)
        scenario.anchoredEveryDay(tuesday, wednesday)
        scenario.anchoredEveryDay(thursday, thursday, count = 3)
        scenario.onThursday()
        scenario.anchoredEveryDay(thursday.plus(1, DateTimeUnit.DAY), lastLookAheadDay)
        val photos = scenario.waitingChore("Sort old photos", Priority.LOW)
        return scenario to photos
    }

    private fun PlanScenario.waitingChore(
        name: String,
        priority: Priority,
        since: LocalDateTime = mondayEvening,
    ): TaskId = chore(name, monday, priority = priority, status = OccurrenceStatus.WAITING, waitingSince = since)

    /** A movable Other task, open for the day, that repeats every Monday from Monday 14 December. */
    private fun weeklyPlants(): Task =
        Task.create(
            id = TaskId("Water the plants"),
            title = "Water the plants",
            date = monday,
            type = TaskType.OTHER,
            anchored = false,
            repeat = RepeatRule.Weekdays(setOf(DayOfWeek.MONDAY)),
            cancelNearNextRepeat = CancelNearNextRepeat.Off,
        )

    // ------------------------------------------------------------ entering the waiting list

    @Test
    fun `AC-17 puts an occurrence with no fitting slot in the 14-day look-ahead on the waiting list`() {
        val scenario = scenario(endOfTuesday)
        // Tuesday 22:00: Sort old photos is left undone. Wednesday 16 to Tuesday 29 are full.
        // Wednesday 30 is empty but lies beyond the look-ahead.
        val photos = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        scenario.anchoredEveryDay(wednesday, lastLookAheadDay)

        val photosAfter = scenario.replan().only(photos)

        assertEquals(OccurrenceStatus.WAITING, photosAfter.status, "no slot fits within 14 days, so it waits")
        assertEquals(
            LocalDateTime(tuesday, LocalTime(22, 0)),
            photosAfter.waitingSince,
            "it records the time it started waiting: now",
        )
    }

    @Test
    fun `AC-17 records the move of an occurrence to the waiting list`() {
        val scenario = scenario(endOfTuesday)
        val photos = scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        scenario.anchoredEveryDay(wednesday, lastLookAheadDay)

        val moves = scenario.result().moves.filter { it.taskId == photos }

        assertEquals(
            listOf(Move(photos, Slot(tuesday, null), MoveTarget.Waiting, MoveReason.Automatic, Actor.PLANNER)),
            moves,
        )
    }

    @Test
    fun `AC-17 never overloads a day with an occurrence that finds no slot`() {
        val scenario = scenario(endOfTuesday)
        scenario.chore("Sort old photos", tuesday, priority = Priority.LOW)
        scenario.anchoredEveryDay(wednesday, lastLookAheadDay)

        val result = scenario.replan()

        generateSequence(tuesday) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= lastLookAheadDay.plus(1, DateTimeUnit.DAY) }
            .forEach { day ->
                assertNotEquals(LoadLevel.OVER, scenario.loadAfter(result, day).level, "$day should not be over")
            }
    }

    @Test
    fun `AC-17 never puts an Anchored occurrence on the waiting list`() {
        val scenario = scenario(endOfTuesday)
        // Medicine is Anchored and left undone on Tuesday; no day ahead has room.
        val medicine = scenario.anchored("Medicine", tuesday)
        scenario.anchoredEveryDay(wednesday, lastLookAheadDay)

        val medicineAfter = scenario.replan().only(medicine)

        assertEquals(OccurrenceStatus.MISSED, medicineAfter.status, "an Anchored task becomes Missed, it never waits")
        assertEquals(tuesday, medicineAfter.date, "an Anchored task stays on its day")
        assertNull(medicineAfter.waitingSince)
    }

    // ------------------------------------------------------------ trying again when room appears

    @Test
    fun `AC-17 keeps an occurrence waiting with its original waiting time while no room appears`() {
        val (scenario, photos) = waitingPhotosAndThursday { anchored("Thursday full", thursday) }

        val photosAfter = scenario.replan().only(photos)

        assertEquals(OccurrenceStatus.WAITING, photosAfter.status)
        assertEquals(mondayEvening, photosAfter.waitingSince, "the time it started waiting does not change")
    }

    @Test
    fun `AC-17 places a waiting occurrence when a task is marked done and frees room`() {
        val (scenario, photos) =
            waitingPhotosAndThursday { chore("Laundry", thursday, status = OccurrenceStatus.DONE) }

        assertPlacedFromWaitingList(scenario.replan(), photos, thursday)
    }

    @Test
    fun `AC-17 places a waiting occurrence when a task is skipped and frees room`() {
        val (scenario, photos) =
            waitingPhotosAndThursday { chore("Laundry", thursday, status = OccurrenceStatus.SKIPPED) }

        assertPlacedFromWaitingList(scenario.replan(), photos, thursday)
    }

    @Test
    fun `AC-17 places a waiting occurrence when a task is cancelled and frees room`() {
        val (scenario, photos) =
            waitingPhotosAndThursday { chore("Laundry", thursday, status = OccurrenceStatus.CANCELLED) }

        assertPlacedFromWaitingList(scenario.replan(), photos, thursday)
    }

    @Test
    fun `AC-17 places a waiting occurrence when capacity is raised`() {
        // Thursday is full with 4 Anchored tasks, but Thursdays now hold 5 tasks.
        val (scenario, photos) =
            waitingPhotosAndThursday {
                anchored("Thursday full", thursday)
                limitOn(DayOfWeek.THURSDAY, DayLimit(energy = 8, tasks = 5))
            }

        assertPlacedFromWaitingList(scenario.replan(), photos, thursday)
    }

    @Test
    fun `AC-17 places a waiting occurrence when busy time is paused`() {
        val scenario = scenario(tuesdayMorning)
        // Work 09:00-17:00 every day costs all 8 energy points, so no day has room,
        // except Thursday 17 December, when work is paused.
        scenario.busy(
            BusyBlock(
                days = DayOfWeek.entries.toSet(),
                start = LocalTime(9, 0),
                end = LocalTime(17, 0),
                energy = 8,
                pauses = listOf(thursday..thursday),
            ),
        )
        val photos = scenario.waitingChore("Sort old photos", Priority.LOW)

        assertPlacedFromWaitingList(scenario.replan(), photos, thursday)
    }

    @Test
    fun `AC-17 tries waiting occurrences again in placement order`() {
        // Thursday has room for exactly one more task. Sort old photos (Low) has
        // waited longer and comes first in the list; Laundry (Normal) goes first.
        val (scenario, photos) = waitingPhotosAndThursday { }
        val laundry =
            scenario.waitingChore("Laundry", Priority.NORMAL, since = LocalDateTime(tuesday, LocalTime(8, 0)))

        val result = scenario.replan()

        assertPlacedFromWaitingList(result, laundry, thursday)
        val photosAfter = result.only(photos)
        assertEquals(OccurrenceStatus.WAITING, photosAfter.status, "no room is left for the Low task")
        assertEquals(mondayEvening, photosAfter.waitingSince, "the Low task keeps the time it started waiting")
    }

    // ------------------------------------------------------------ repeats on the waiting list

    @Test
    fun `AC-17 cancels a repeating occurrence still waiting when its next repeat arrives`() {
        // Monday 21 December, 10:00. Last Monday's watering has waited since Monday
        // 14 December 22:00; this Monday's watering is planned for today.
        val scenario = scenario(Now(nextMonday, LocalTime(10, 0)))
        val plants = weeklyPlants()
        val lastWeek = Occurrence(plants.id, monday, null, OccurrenceStatus.WAITING, waitingSince = mondayEvening)
        val thisWeek = Occurrence(plants.id, nextMonday, null)
        scenario.series(plants, listOf(lastWeek, thisWeek))
        scenario.anchoredEveryDay(nextMonday, nextMonday, count = 3)
        scenario.anchoredEveryDay(nextMonday.plus(1, DateTimeUnit.DAY), nextMonday.plus(14, DateTimeUnit.DAY))

        val result = scenario.replan()

        val old = result.all(plants.id).filter { it != thisWeek }
        assertEquals(1, old.size, "last week's occurrence is still there, once: $old")
        assertEquals(OccurrenceStatus.CANCELLED, old.single().status, "it is cancelled, not kept waiting")
        assertEquals(thisWeek, result.planned(plants.id), "this week's occurrence stays planned for today")
    }

    @Test
    fun `AC-17 records the cancel of a waiting repeat with the reason that its next repeat arrived`() {
        // The same Monday 21 December, 10:00 as above: last Monday's watering is cancelled.
        val scenario = scenario(Now(nextMonday, LocalTime(10, 0)))
        val plants = weeklyPlants()
        val lastWeek = Occurrence(plants.id, monday, null, OccurrenceStatus.WAITING, waitingSince = mondayEvening)
        val thisWeek = Occurrence(plants.id, nextMonday, null)
        scenario.series(plants, listOf(lastWeek, thisWeek))
        scenario.anchoredEveryDay(nextMonday, nextMonday, count = 3)
        scenario.anchoredEveryDay(nextMonday.plus(1, DateTimeUnit.DAY), nextMonday.plus(14, DateTimeUnit.DAY))

        val moves = scenario.result().moves.filter { it.taskId == plants.id }

        assertEquals(
            listOf(
                Move(plants.id, Slot(monday, null), MoveTarget.Cancelled, MoveReason.NextRepeatArrived, Actor.PLANNER),
            ),
            moves,
        )
    }

    @Test
    fun `AC-17 keeps a repeating occurrence waiting until its next repeat arrives`() {
        // Sunday 20 December, 10:00, the day before the next repeat. No day has room.
        val scenario = scenario(Now(sunday, LocalTime(10, 0)))
        val plants = weeklyPlants()
        val lastWeek = Occurrence(plants.id, monday, null, OccurrenceStatus.WAITING, waitingSince = mondayEvening)
        val thisWeek = Occurrence(plants.id, nextMonday, null)
        scenario.series(plants, listOf(lastWeek, thisWeek))
        scenario.anchoredEveryDay(sunday, sunday)
        scenario.anchoredEveryDay(nextMonday, nextMonday, count = 3)
        scenario.anchoredEveryDay(nextMonday.plus(1, DateTimeUnit.DAY), sunday.plus(14, DateTimeUnit.DAY))

        val result = scenario.replan()

        val old = result.all(plants.id).single { it.date != nextMonday || it.status != OccurrenceStatus.PLANNED }
        assertEquals(OccurrenceStatus.WAITING, old.status, "the next repeat has not arrived yet")
        assertEquals(mondayEvening, old.waitingSince)
    }

    @Test
    fun `AC-17 never cancels a one-off occurrence however long it waits`() {
        // Sort old photos (no repeat) has waited since 1 December. No day has room.
        val scenario = scenario(tuesdayMorning)
        val since = LocalDateTime(LocalDate(2026, 12, 1), LocalTime(22, 0))
        val photos =
            scenario.chore(
                "Sort old photos",
                LocalDate(2026, 12, 1),
                priority = Priority.LOW,
                status = OccurrenceStatus.WAITING,
                waitingSince = since,
            )
        scenario.anchoredEveryDay(tuesday, lastLookAheadDay)

        val photosAfter = scenario.replan().only(photos)

        assertEquals(OccurrenceStatus.WAITING, photosAfter.status)
        assertEquals(since, photosAfter.waitingSince)
    }

    private fun assertPlacedFromWaitingList(
        result: Replanned,
        id: TaskId,
        expectedDay: LocalDate,
    ) {
        val placed = result.planned(id)
        assertEquals(expectedDay, placed.date, "${id.value} should be placed on the day where room appeared")
        assertNull(placed.waitingSince, "${id.value} is no longer waiting")
        assertTrue(result.all(id).none { it.status == OccurrenceStatus.WAITING }, "${id.value} left the list")
    }
}
