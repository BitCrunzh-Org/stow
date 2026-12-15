package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceOverrides
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * T-35 per-occurrence edits in planning (spec 003 AC-48: "Planning uses the
 * changed energy and duration for that day"; plan 003 "Per-occurrence
 * edits"; OQ-4 (b) #73). The user changed the energy or the duration of one
 * time of a task "only this time"; the planner must count and place that time
 * with the changed values, and every other time of the series with the
 * series' values.
 *
 * Expected API (the domain shape is the test-writer's choice, see the T-35
 * report; plan.md says the planner applies it like `Task.forOccurrence` does
 * for `ignoresDoneBy`):
 *
 *     // app.stow.domain
 *     data class OccurrenceOverrides(
 *         val title: String? = null, val energy: Energy? = null,
 *         val duration: Duration? = null, val note: String? = null)
 *     Occurrence(..., val overrides: OccurrenceOverrides? = null)
 *
 * A null field means "same as the series". Moving an occurrence keeps its
 * overrides. As in `PostponeToAnotherDayTest`, times on later days are only
 * checked against what they must stay clear of, never pinned exactly (open
 * issues #17, #18, #19).
 *
 * The days: Tuesday 15 December 2026 onward. Waking hours are 08:00 to 22:00;
 * mornings 08:00 to 12:00. Each day holds 4 energy points and 6 tasks unless
 * a test says otherwise.
 */
class OccurrenceOverridesTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val nextTuesday = LocalDate(2026, 12, 22)

    private val tuesdayMorning = Now(tuesday, LocalTime(9, 0))
    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))
    private val fourPointsSixTasks = DayLimit(energy = 4, tasks = 6)

    private fun scenario(
        now: Now = tuesdayAfternoon,
        limit: DayLimit = fourPointsSixTasks,
    ): PlanScenario = PlanScenario(now, limit)

    private fun energy(points: Int): OccurrenceOverrides = OccurrenceOverrides(energy = Energy(points))

    private fun duration(length: Duration): OccurrenceOverrides = OccurrenceOverrides(duration = length)

    /** Water the plants every Tuesday: open for the day, 1 point, Anchored or not. */
    private fun plants(anchored: Boolean = false): Task =
        Task.create(
            id = TaskId("Water the plants"),
            title = "Water the plants",
            date = tuesday,
            type = TaskType.HOUSEHOLD,
            anchored = anchored,
            energy = Energy(1),
            repeat = RepeatRule.Weekdays(setOf(DayOfWeek.TUESDAY)),
        )

    /** Physiotherapy every Wednesday at 08:00: Anchored, 30 minutes, no rest after. */
    private fun physio(): Task =
        Task.create(
            id = TaskId("Physio 08:00"),
            title = "Physio 08:00",
            date = wednesday,
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(8, 0),
            anchored = true,
            energy = Energy(1),
            duration = 30.minutes,
            restAfter = Duration.ZERO,
            repeat = RepeatRule.Weekdays(setOf(DayOfWeek.WEDNESDAY)),
        )

    /** Call the bank at 08:00 today, in the morning: movable, 1 point, 30 minutes, no rest after. */
    private fun PlanScenario.callTheBank(overrides: OccurrenceOverrides? = null): TaskId {
        val task =
            Task.create(
                id = TaskId("Call the bank"),
                title = "Call the bank",
                date = tuesday,
                type = TaskType.OTHER,
                timeMode = TimeMode.FIXED_TIME,
                time = LocalTime(8, 0),
                preferredTime = PreferredTime.MORNING,
                anchored = false,
                energy = Energy(1),
                duration = 30.minutes,
                restAfter = Duration.ZERO,
                repeat = RepeatRule.None,
            )
        return series(task, listOf(Occurrence(task.id, tuesday, LocalTime(8, 0), overrides = overrides)))
    }

    /** Laundry every 14 days from [from]: open for the day, [points] energy points. */
    private fun laundryTask(
        points: Int,
        from: LocalDate,
    ): Task =
        Task.create(
            id = TaskId("Laundry"),
            title = "Laundry",
            date = from,
            type = TaskType.HOUSEHOLD,
            energy = Energy(points),
            repeat = RepeatRule.EveryNDays(14),
        )

    private fun laundryOn(
        day: LocalDate,
        overrides: OccurrenceOverrides?,
    ): Occurrence = Occurrence(TaskId("Laundry"), day, null, overrides = overrides)

    private fun PlanScenario.postpone(id: TaskId): PlanResult {
        val input = input()
        return Planner.postponeToAnotherDay(input, occurrence(id), input.now)
    }

    private fun minutesOf(time: LocalTime): Int = time.hour * 60 + time.minute

    // ------------------------------------------------------------ the day load

    @Test
    fun `AC-48 the day load counts the changed energy of this time instead of the series energy`() {
        // Tuesday: Water the plants (1 point) was changed to 3 points this time only.
        val scenario = scenario()
        val task = plants()
        scenario.series(task, listOf(Occurrence(task.id, tuesday, null, overrides = energy(3))))

        val load = Planner.dayLoad(scenario.input(), tuesday)

        assertEquals(3, load.energy)
        assertEquals(1, load.count)
    }

    @Test
    fun `AC-48 the other times of the series keep the series energy in their day load`() {
        // Water the plants on Tuesday was changed to 3 points; next Tuesday's time was not.
        val scenario = scenario()
        val task = plants()
        scenario.series(
            task,
            listOf(
                Occurrence(task.id, tuesday, null, overrides = energy(3)),
                Occurrence(task.id, nextTuesday, null),
            ),
        )

        assertEquals(3, Planner.dayLoad(scenario.input(), tuesday).energy)
        assertEquals(1, Planner.dayLoad(scenario.input(), nextTuesday).energy)
    }

    @Test
    fun `AC-48 changing only the title or the note of this time leaves its day load at the series energy`() {
        val scenario = scenario()
        val task = plants()
        val onlyText = OccurrenceOverrides(title = "Water the plants and the herbs", note = "Use the blue can")
        scenario.series(task, listOf(Occurrence(task.id, tuesday, null, overrides = onlyText)))

        assertEquals(1, Planner.dayLoad(scenario.input(), tuesday).energy)
    }

    @Test
    fun `AC-48 the day load shows a day as full when the changed energy of one time fills it`() {
        // 4 points a day. Water the plants changed to 3 points this time plus the bins (1) fill Tuesday;
        // with the series' 1 point the day would still have room.
        val scenario = scenario()
        val task = plants()
        scenario.series(task, listOf(Occurrence(task.id, tuesday, null, overrides = energy(3))))
        scenario.anchored("Take out the bins", tuesday, energy = 1)

        assertEquals(LoadLevel.FULL, Planner.dayLoad(scenario.input(), tuesday).level)
    }

    // ------------------------------------------------------------ placing with the changed energy

    @Test
    fun `AC-48 a postponed time with a higher changed energy skips a day that only has room for the series energy`() {
        // Wednesday already holds 2 points. Laundry is 1 point in the series, so it would fit on Wednesday,
        // but this time it was changed to 3 points: 2 + 3 is over 4, so it goes to Thursday.
        val scenario = scenario()
        scenario.anchored("Dentist", wednesday, energy = 2)
        val laundry = scenario.series(laundryTask(points = 1, from = tuesday), listOf(laundryOn(tuesday, energy(3))))

        val result = Replanned(scenario.postpone(laundry).occurrences)

        assertEquals(thursday, result.dateOf(laundry))
    }

    @Test
    fun `AC-48 a postponed time with a lower changed energy fits a day that has no room for the series energy`() {
        // Wednesday already holds 3 points. Laundry is 3 points in the series, but only 1 this time.
        val scenario = scenario()
        scenario.anchored("Dentist", wednesday, energy = 3)
        val laundry = scenario.series(laundryTask(points = 3, from = tuesday), listOf(laundryOn(tuesday, energy(1))))

        val result = Replanned(scenario.postpone(laundry).occurrences)

        assertEquals(wednesday, result.dateOf(laundry))
    }

    @Test
    fun `AC-48 another task does not fit on a day where one time was changed to a higher energy`() {
        // Tuesday 09:00. Laundry was left undone on Monday and is re-planned now. Tuesday holds Water the
        // plants, Anchored, changed from 1 to 3 points this time: 3 + 2 is over 4, so Laundry goes to Wednesday.
        val scenario = scenario(now = tuesdayMorning)
        val task = plants(anchored = true)
        scenario.series(task, listOf(Occurrence(task.id, tuesday, null, overrides = energy(3))))
        val laundry = scenario.chore("Laundry", monday, energy = 2)

        val result = scenario.replan()

        assertEquals(wednesday, result.dateOf(laundry))
    }

    @Test
    fun `AC-48 a re-planned time is placed with its changed energy`() {
        // Tuesday 09:00. Laundry (1 point) was left undone on Monday; this time it was changed to 3 points.
        // Tuesday already holds 2 points, so it cannot go on Tuesday and goes to Wednesday.
        val scenario = scenario(now = tuesdayMorning)
        scenario.anchored("Dentist", tuesday, energy = 2)
        val laundry = scenario.series(laundryTask(points = 1, from = monday), listOf(laundryOn(monday, energy(3))))

        val result = scenario.replan()

        assertEquals(wednesday, result.dateOf(laundry))
    }

    // ------------------------------------------------------------ placing with the changed duration

    @Test
    fun `AC-48 a fixed time changed to last longer this time keeps other fixed tasks clear of its whole length`() {
        // Physio on Wednesday at 08:00 lasts 30 minutes in the series, but 3 hours this time (08:00 to 11:00).
        // Call the bank is postponed from Tuesday morning to Wednesday morning; it may not start before 11:00.
        val scenario = scenario(limit = DayLimit(energy = 8, tasks = 6))
        val task = physio()
        val longThisTime = Occurrence(task.id, wednesday, LocalTime(8, 0), overrides = duration(180.minutes))
        scenario.series(task, listOf(longThisTime))
        val bank = scenario.callTheBank()

        val placed = Replanned(scenario.postpone(bank).occurrences).planned(bank)

        val time = placed.time
        assertTrue(
            placed.date != wednesday || (time != null && minutesOf(time) >= minutesOf(LocalTime(11, 0))),
            "Call the bank must stay clear of the long physio on Wednesday: $placed",
        )
    }

    @Test
    fun `AC-48 a fixed task changed to last longer this time is placed where its whole changed length fits`() {
        // Wednesday has busy time from 12:00 to 13:00. Call the bank lasts 30 minutes in the series but 5 hours
        // this time, so no start in the morning fits on Wednesday: it must not overlap 12:00 to 13:00 and must
        // end by 22:00.
        val scenario = scenario(limit = DayLimit(energy = 8, tasks = 6))
        val lunch = BusyBlock(setOf(DayOfWeek.WEDNESDAY), start = LocalTime(12, 0), end = LocalTime(13, 0), energy = 0)
        scenario.busy(lunch)
        val bank = scenario.callTheBank(overrides = duration(300.minutes))

        val placed = Replanned(scenario.postpone(bank).occurrences).planned(bank)

        val time = placed.time
        if (placed.date == wednesday) {
            val start = minutesOf(requireNotNull(time) { "a fixed-time task keeps a time: $placed" })
            assertTrue(start >= minutesOf(LocalTime(13, 0)), "clear of the busy time: $placed")
            assertTrue(start + 300 <= minutesOf(LocalTime(22, 0)), "ends within waking hours: $placed")
        }
    }

    // ------------------------------------------------------------ keeping the changes

    @Test
    fun `AC-48 a postponed time keeps the values changed for it`() {
        val scenario = scenario()
        val changed = OccurrenceOverrides(title = "Laundry and towels", energy = Energy(2), note = "Hot wash")
        val laundry = scenario.series(laundryTask(points = 1, from = tuesday), listOf(laundryOn(tuesday, changed)))

        val placed = Replanned(scenario.postpone(laundry).occurrences).planned(laundry)

        assertEquals(wednesday, placed.date)
        assertEquals(changed, placed.overrides)
    }

    @Test
    fun `AC-48 a re-planned time keeps the values changed for it`() {
        val scenario = scenario(now = tuesdayMorning)
        val changed = OccurrenceOverrides(title = "Laundry and towels", duration = 90.minutes)
        val laundry = scenario.series(laundryTask(points = 1, from = monday), listOf(laundryOn(monday, changed)))

        val placed = scenario.replan().planned(laundry)

        assertTrue(placed.date >= tuesday, "re-planned to today or later: $placed")
        assertEquals(changed, placed.overrides)
    }

    // ------------------------------------------------------------ Anchored tasks never move

    @Test
    fun `AC-48 an Anchored time changed to a higher energy stays on its day even when that makes the day over`() {
        // Tuesday 09:00, 4 points a day. Water the plants (Anchored) was changed to 3 points this time and
        // Tuesday also holds 2 Anchored points: 5 is over 4, but nothing Anchored may move.
        val scenario = scenario(now = tuesdayMorning)
        val task = plants(anchored = true)
        val original = Occurrence(task.id, tuesday, null, overrides = energy(3))
        val plantsId = scenario.series(task, listOf(original))
        scenario.anchored("Dentist", tuesday, energy = 2)

        val result = scenario.result()

        assertEquals(listOf(original), result.occurrences.filter { it.taskId == plantsId })
        assertTrue(result.moves.none { it.taskId == plantsId }, "no move for the Anchored task: ${result.moves}")
    }

    @Test
    fun `AC-48 the planner gives the same result twice for the same plan with changed values`() {
        val scenario = scenario(now = tuesdayMorning)
        val task = plants(anchored = true)
        scenario.series(task, listOf(Occurrence(task.id, tuesday, null, overrides = energy(3))))
        scenario.chore("Laundry", monday, energy = 2)
        scenario.chore("Dishes", monday, energy = 1)

        assertEquals(scenario.result(), scenario.result())
    }

    @Test
    fun `AC-48 an occurrence with no changed values is planned as before`() {
        // Same as the higher-energy case above, without the change: Laundry (2) fits next to 1 point on Tuesday.
        val scenario = scenario(now = tuesdayMorning)
        val task = plants(anchored = true)
        scenario.series(task, listOf(Occurrence(task.id, tuesday, null)))
        val laundry = scenario.chore("Laundry", monday, energy = 2)

        val result = scenario.replan()

        assertEquals(tuesday, result.dateOf(laundry))
        assertEquals(OccurrenceStatus.PLANNED, result.planned(laundry).status)
    }
}
