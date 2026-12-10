package app.stow.planner

import app.stow.domain.CancelNearNextRepeat
import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.UserSettings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-9 repeats in re-planning (AC-19). Expected values come from spec 001 AC-19
 * and the *Tasks* spec: "Cancel near next repeat" and repetition rules 1-2:
 *
 * - with cancel near next repeat on (N days), an occurrence whose only fitting
 *   slots are within N days of the series' next occurrence is Cancelled
 *   instead of moved;
 * - with it off, a moved occurrence is still dropped once the next occurrence
 *   arrives, so the user never sees two;
 * - a task's N follows the user's setting unless the task overrides it with its
 *   own number of days or with off (owner answer to issue #13).
 *
 * Expected API (beyond T-1 to T-8):
 *
 *     // shared/domain, Task.kt
 *     sealed interface CancelNearNextRepeat {
 *         data object FollowUser : CancelNearNextRepeat
 *         data object Off : CancelNearNextRepeat
 *         data class Days(val n: Int) : CancelNearNextRepeat
 *     }
 *     Task.cancelNearNextRepeat: CancelNearNextRepeat      // replaces cancelNearNextRepeatDays: Int?
 *     Task.create(..., cancelNearNextRepeat = CancelNearNextRepeat.FollowUser, ...)
 *     fun Task.cancelNearNextRepeatDays(settings: UserSettings): Int?   // null when off
 *
 *     // shared/planner, Moves.kt
 *     data class MoveReason.NearNextRepeat(val nextDate: LocalDate) : MoveReason
 *
 * Only dates and statuses are asserted; all tasks here are open for the day.
 *
 * The days: Vacuuming is a Household task (movable, energy 2) every Saturday
 * from Saturday 12 December 2026. It is left undone on Saturday 12; its next
 * occurrence is Saturday 19 December. Each day holds 8 energy points and
 * 4 tasks; a "full" day holds 4 Anchored tasks, which never move. Saturday 19
 * holds its own Vacuuming and, when full, 3 Anchored tasks. The look-ahead
 * from Saturday 12 runs to Saturday 26 December.
 */
class RepeatsTest {
    private val saturday = LocalDate(2026, 12, 12)
    private val sunday = LocalDate(2026, 12, 13)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val nextSaturday = LocalDate(2026, 12, 19)
    private val nextSunday = LocalDate(2026, 12, 20)
    private val lastFilledDay = LocalDate(2026, 12, 27)

    private val endOfSaturday = Now(saturday, LocalTime(22, 0))
    private val nextSaturdayMorning = Now(nextSaturday, LocalTime(10, 0))

    private val eightPointsFourTasks = DayLimit(energy = 8, tasks = 4)

    private val vacuuming = TaskId("Vacuuming")

    /** The series' own next occurrence, Planned and never moved. */
    private val nextVacuuming = Occurrence(vacuuming, nextSaturday, null)

    private val userOff = UserSettings.DEFAULT.copy(cancelNearNextRepeatDays = null)

    private fun withUserDays(n: Int) = UserSettings.DEFAULT.copy(cancelNearNextRepeatDays = n)

    /**
     * Saturday 12, 22:00. Every day from Sunday 13 onward is full, except the
     * days in [freeDays], which are empty (Saturday 19 then only holds its own
     * Vacuuming).
     */
    private fun scenario(
        freeDays: Set<LocalDate>,
        settings: UserSettings = UserSettings.DEFAULT,
        now: Now = endOfSaturday,
    ): PlanScenario {
        val scenario = PlanScenario(now, eightPointsFourTasks, settings)
        generateSequence(sunday) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= lastFilledDay }
            .filter { it !in freeDays }
            .forEach { day -> scenario.anchoredTasks("Anchored on $day", day, if (day == nextSaturday) 3 else 4) }
        return scenario
    }

    /**
     * Adds weekly Vacuuming with [setting]: the undone occurrence [missed]
     * (Saturday 12 by default) and its own next occurrence on Saturday 19.
     */
    private fun PlanScenario.weeklyVacuuming(
        setting: CancelNearNextRepeat = CancelNearNextRepeat.FollowUser,
        missed: Occurrence = Occurrence(vacuuming, saturday, null),
    ): TaskId {
        val task =
            Task.create(
                id = vacuuming,
                title = "Vacuuming",
                date = saturday,
                type = TaskType.HOUSEHOLD,
                anchored = false,
                repeat = RepeatRule.Weekdays(setOf(DayOfWeek.SATURDAY)),
                cancelNearNextRepeat = setting,
            )
        return series(task, listOf(missed, nextVacuuming))
    }

    /** Every Vacuuming occurrence except the untouched next one on Saturday 19. */
    private fun Replanned.missedVacuuming(): Occurrence =
        all(vacuuming).filterNot { it == nextVacuuming }.singleOrNull()
            ?: error("Expected one Vacuuming occurrence besides the next one in $occurrences")

    private fun assertCancelledOnItsDay(
        replanned: Replanned,
        day: LocalDate = saturday,
    ) {
        val missed = replanned.missedVacuuming()
        assertEquals(OccurrenceStatus.CANCELLED, missed.status, "it is cancelled instead of moved")
        assertEquals(day, missed.date, "a cancelled occurrence is not moved")
        assertOnlyTheNextOneIsPlanned(replanned)
    }

    private fun assertMovedTo(
        replanned: Replanned,
        day: LocalDate,
    ) {
        val missed = replanned.missedVacuuming()
        assertEquals(OccurrenceStatus.PLANNED, missed.status, "it is moved, not cancelled")
        assertEquals(day, missed.date)
    }

    /** Two never show at once: the next occurrence is the only Planned one, untouched. */
    private fun assertOnlyTheNextOneIsPlanned(replanned: Replanned) {
        assertEquals(
            listOf(nextVacuuming),
            replanned.all(vacuuming).filter { it.status == OccurrenceStatus.PLANNED },
            "only the next occurrence on Saturday 19 is planned",
        )
    }

    // ------------------------------------------------------------ setting follows the user (inherited)

    @Test
    fun `AC-19 moves a repeating occurrence as usual when a slot far from the next repeat fits`() {
        // User setting: 2 days (default). Sunday 13 is free, 6 days before Saturday 19.
        val scenario = scenario(freeDays = setOf(sunday))
        scenario.weeklyVacuuming()

        assertMovedTo(scenario.replan(), sunday)
    }

    @Test
    fun `AC-19 cancels a repeating occurrence whose only slot is within the user's 2 days of the next repeat`() {
        // User setting: 2 days (default). The only free day is Friday 18, 1 day before Saturday 19.
        val scenario = scenario(freeDays = setOf(friday))
        scenario.weeklyVacuuming()

        assertCancelledOnItsDay(scenario.replan())
    }

    @Test
    fun `AC-19 records the cancellation as a move to Cancelled with the reason near next repeat`() {
        val scenario = scenario(freeDays = setOf(friday))
        scenario.weeklyVacuuming()

        val moves = scenario.result().moves.filter { it.taskId == vacuuming }

        assertEquals(
            listOf(
                Move(
                    vacuuming,
                    Slot(saturday, null),
                    MoveTarget.Cancelled,
                    MoveReason.NearNextRepeat(nextSaturday),
                    Actor.PLANNER,
                ),
            ),
            moves,
            "shown as: Cancelled, next one is on Saturday 19",
        )
    }

    @Test
    fun `AC-19 a task that follows the user setting uses the user's own number of days`() {
        // User setting: 4 days. The only free day is Wednesday 16, 3 days before Saturday 19.
        val scenario = scenario(freeDays = setOf(wednesday), settings = withUserDays(4))
        scenario.weeklyVacuuming(CancelNearNextRepeat.FollowUser)

        assertCancelledOnItsDay(scenario.replan())
    }

    @Test
    fun `AC-19 a task that follows the user setting moves as usual when the user has turned it off`() {
        // User setting: off. The only free day is Friday 18, 1 day before Saturday 19.
        val scenario = scenario(freeDays = setOf(friday), settings = userOff)
        scenario.weeklyVacuuming(CancelNearNextRepeat.FollowUser)

        assertMovedTo(scenario.replan(), friday)
    }

    // ------------------------------------------------------------ the boundary, counted back from the next repeat

    @Test
    fun `AC-19 cancels when the only slot is exactly the user's 2 days before the next repeat`() {
        // User setting: 2 days (default). The only free day is Thursday 17, exactly 2 days before Saturday 19.
        val scenario = scenario(freeDays = setOf(thursday))
        scenario.weeklyVacuuming()

        assertCancelledOnItsDay(scenario.replan())
    }

    @Test
    fun `AC-19 records a cancellation exactly 2 days before the next repeat with the reason near next repeat`() {
        val scenario = scenario(freeDays = setOf(thursday))
        scenario.weeklyVacuuming()

        val moves = scenario.result().moves.filter { it.taskId == vacuuming }

        assertEquals(
            listOf(
                Move(
                    vacuuming,
                    Slot(saturday, null),
                    MoveTarget.Cancelled,
                    MoveReason.NearNextRepeat(nextSaturday),
                    Actor.PLANNER,
                ),
            ),
            moves,
        )
    }

    @Test
    fun `AC-19 moves when the only slot is 3 days before the next repeat with the user's 2 days`() {
        // User setting: 2 days (default). The only free day is Wednesday 16, 3 days before Saturday 19.
        val scenario = scenario(freeDays = setOf(wednesday))
        scenario.weeklyVacuuming()

        assertMovedTo(scenario.replan(), wednesday)
    }

    // ------------------------------------------------------------ per-task override

    @Test
    fun `AC-19 a task's own larger number of days overrides the user setting`() {
        // User setting: 2 days. Task: 4 days. The only free day is Wednesday 16, 3 days before Saturday 19.
        val scenario = scenario(freeDays = setOf(wednesday))
        scenario.weeklyVacuuming(CancelNearNextRepeat.Days(4))

        assertCancelledOnItsDay(scenario.replan())
    }

    @Test
    fun `AC-19 a task's own smaller number of days overrides the user setting`() {
        // User setting: 4 days. Task: 1 day. The only free day is Wednesday 16, 3 days before Saturday 19.
        val scenario = scenario(freeDays = setOf(wednesday), settings = withUserDays(4))
        scenario.weeklyVacuuming(CancelNearNextRepeat.Days(1))

        assertMovedTo(scenario.replan(), wednesday)
    }

    @Test
    fun `AC-19 a task turned off moves as usual even when the user setting is on`() {
        // User setting: 2 days. Task: off. The only free day is Friday 18, 1 day before Saturday 19.
        val scenario = scenario(freeDays = setOf(friday))
        scenario.weeklyVacuuming(CancelNearNextRepeat.Off)

        assertMovedTo(scenario.replan(), friday)
    }

    @Test
    fun `AC-19 a task's own number of days applies even when the user has turned the setting off`() {
        // User setting: off. Task: 2 days. The only free day is Friday 18, 1 day before Saturday 19.
        val scenario = scenario(freeDays = setOf(friday), settings = userOff)
        scenario.weeklyVacuuming(CancelNearNextRepeat.Days(2))

        assertCancelledOnItsDay(scenario.replan())
    }

    // ------------------------------------------------------------ never onto or past the next repeat

    @Test
    fun `AC-19 with the setting on never moves an occurrence onto or past its next repeat`() {
        // User setting: 2 days. Sunday 13 to Friday 18 are full; Saturday 19 and Sunday 20 have room.
        val scenario = scenario(freeDays = setOf(nextSaturday, nextSunday))
        scenario.weeklyVacuuming()

        val replanned = scenario.replan()

        assertEquals(OccurrenceStatus.CANCELLED, replanned.missedVacuuming().status)
        assertOnlyTheNextOneIsPlanned(replanned)
    }

    // ------------------------------------------------------------ no pile-ups (setting off)

    @Test
    fun `AC-19 with the setting off a moved occurrence is dropped once the next occurrence arrives`() {
        // Setting off. Vacuuming was moved from Saturday 12 to Friday 18 and left undone again.
        // It is now Saturday 19, 10:00, the day of the next Vacuuming, and Saturday 19 has room.
        val scenario = scenario(freeDays = setOf(nextSaturday), settings = userOff, now = nextSaturdayMorning)
        scenario.weeklyVacuuming(missed = Occurrence(vacuuming, friday, null, moveCount = 1))

        val replanned = scenario.replan()

        assertCancelledOnItsDay(replanned, day = friday)
    }

    @Test
    fun `AC-19 records a dropped moved occurrence as a move to Cancelled because the next repeat arrived`() {
        val scenario = scenario(freeDays = setOf(nextSaturday), settings = userOff, now = nextSaturdayMorning)
        scenario.weeklyVacuuming(missed = Occurrence(vacuuming, friday, null, moveCount = 1))

        val moves = scenario.result().moves.filter { it.taskId == vacuuming }

        assertEquals(
            listOf(
                Move(vacuuming, Slot(friday, null), MoveTarget.Cancelled, MoveReason.NextRepeatArrived, Actor.PLANNER),
            ),
            moves,
        )
    }

    @Test
    fun `AC-19 with the setting off never moves an occurrence onto or past its next repeat`() {
        // Setting off. Sunday 13 to Friday 18 are full; Saturday 19 and Sunday 20 have room.
        val scenario = scenario(freeDays = setOf(nextSaturday, nextSunday), settings = userOff)
        scenario.weeklyVacuuming()

        val replanned = scenario.replan()

        // Whether it waits until Saturday 19 (then cancelled, AC-17) or is cancelled now is not stated.
        val status = replanned.missedVacuuming().status
        assertTrue(
            status == OccurrenceStatus.WAITING || status == OccurrenceStatus.CANCELLED,
            "it waits or is cancelled, but is never placed next to the next one: $status",
        )
        assertOnlyTheNextOneIsPlanned(replanned)
    }

    // ------------------------------------------------------------ what the rule does not touch

    @Test
    fun `AC-19 never cancels a task that does not repeat however late its only slot is`() {
        // User setting: 2 days. The only free day is Friday 18.
        val scenario = scenario(freeDays = setOf(friday))
        val photos = scenario.chore("Sort old photos", saturday)

        val photosAfter = scenario.replan().planned(photos)

        assertEquals(friday, photosAfter.date, "a one-off task has no next repeat, so it moves")
    }

    @Test
    fun `AC-19 never moves or cancels an Anchored repeating task - it becomes Missed on its day`() {
        // Daily medicine is Anchored. Saturday 12's dose is left undone; the next dose is Sunday 13.
        val scenario = scenario(freeDays = setOf(sunday))
        val medicine =
            Task.create(
                id = TaskId("Medicine"),
                title = "Medicine",
                date = saturday,
                type = TaskType.DAILY_CARE,
                time = LocalTime(9, 0),
                anchored = true,
                repeat = RepeatRule.Daily,
                cancelNearNextRepeat = CancelNearNextRepeat.Days(2),
            )
        val sundayDose = Occurrence(medicine.id, sunday, LocalTime(9, 0))
        scenario.series(medicine, listOf(Occurrence(medicine.id, saturday, LocalTime(9, 0)), sundayDose))

        val result = scenario.result()
        val saturdayDose = result.occurrences.single { it.taskId == medicine.id && it != sundayDose }

        assertEquals(OccurrenceStatus.MISSED, saturdayDose.status, "an Anchored task is Missed, not Cancelled")
        assertEquals(saturday, saturdayDose.date, "an Anchored task stays on its day")
        assertTrue(result.occurrences.contains(sundayDose), "the next dose is untouched")
        assertEquals(emptyList(), result.moves.filter { it.taskId == medicine.id }, "no move for an Anchored task")
    }
}
