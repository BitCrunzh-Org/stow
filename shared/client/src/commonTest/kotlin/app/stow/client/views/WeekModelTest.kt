package app.stow.client.views

import app.stow.api.Action
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.WeekFixtures.FRIDAY
import app.stow.client.views.WeekFixtures.SATURDAY
import app.stow.client.views.WeekFixtures.THURSDAY
import app.stow.client.views.WeekFixtures.WEDNESDAY
import app.stow.client.views.WeekFixtures.YESTERDAY
import app.stow.client.views.WeekFixtures.day
import app.stow.client.views.WeekFixtures.plan
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.planner.LoadLevel
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T-13 Week logic (spec 003 AC-30, AC-31; plan 003 "views/WeekModel.kt";
 * Views "Week view"; Tasks "Manual moves", "Anchor icon").
 *
 * Intended API (names chosen here):
 * - `WeekModel.of(plan: ShownPlan, now: Now): Week`
 * - `Week(days: List<WeekDay>, waitingCount: Int, expiredCount: Int)`; a line
 *   is hidden when its count is 0 (counts are the sizes of `Lists.waiting`
 *   and the unfiltered `Lists.expired`).
 * - `WeekDay(date, dayOfWeek, taskCount: Int?, load: LoadLevel?,
 *   birthdays: List<String>, rows: List<TodayRow>)`: [taskCount] is the
 *   number of Planned occurrences on the day, null while the Week "Tasks per
 *   day" detail is off; [load] is `Planner.dayLoad(...).level`, null while
 *   the Week "Day load" detail is off or without plan settings; [birthdays]
 *   are the shown titles of the day's Planned Birthday tasks; [rows] are the
 *   day's Planned occurrences (what can be dragged). Tapping a day opens
 *   `TodayModel.of(plan, now, null, day = date)` (T-12).
 * - `WeekModel.drag(plan, occurrenceId, toDate, now): HandMove`, with
 *   `HandMove.Move(actions)`, `HandMove.AskUnanchor(taskId, title, …)` with
 *   `answer(unanchor: Boolean): List<Action>`, and `HandMove.NoMove`.
 *   Actions carry `clientActionId = ""`; the queue gives the real id.
 *
 * Scenario: see [WeekFixtures]; today is Tuesday 15 December 2026 at 15:00.
 */
class WeekModelTest {
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dishes = openTask("dishes", title = "Opvask")
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val birthday =
        openTask("mum", title = "Mors fødselsdag", energy = 1, anchored = true).copy(type = TaskType.BIRTHDAY)

    /** [count] open tasks of 2 energy points, ids `task-<prefix>1` and on. */
    private fun chores(
        prefix: String,
        count: Int,
    ) = (1..count).map { openTask("$prefix$it") }

    private fun week(plan: ShownPlan): Week = WeekModel.of(plan, afternoon)

    // Day rows (AC-30)

    @Test
    fun `AC-30 shows today and the next 6 days as one row each`() {
        val days = week(plan(emptyList())).days

        assertEquals((0..6).map { day(it) }, days.map { it.date })
        assertEquals(
            listOf(
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
                DayOfWeek.SATURDAY,
                DayOfWeek.SUNDAY,
                DayOfWeek.MONDAY,
            ),
            days.map { it.dayOfWeek },
        )
    }

    @Test
    fun `AC-30 counts the Planned tasks of each day`() {
        val plan =
            plan(
                listOf(laundry, dishes, medicine),
                listOf(
                    occurrenceOf(laundry, THURSDAY),
                    occurrenceOf(dishes, THURSDAY),
                    occurrenceOf(medicine, THURSDAY, status = OccurrenceStatus.DONE),
                    occurrenceOf(medicine, FRIDAY, status = OccurrenceStatus.SKIPPED),
                ),
            )

        val days = week(plan).days

        assertEquals(2, days.single { it.date == THURSDAY }.taskCount)
        assertEquals(0, days.single { it.date == FRIDAY }.taskCount)
    }

    @Test
    fun `AC-30 AC-25a today's tasks whose time is over stay on today in time order and are counted`() {
        // It is 15:00: the walk at 9:00 and the call at 13:00 are in "Tidligere" in Today.
        val call = fixedTask("call", LocalTime(13, 0))
        val walk = fixedTask("walk", LocalTime(9, 0))
        val plan = TodayFixtures.shownToday(laundry, medicine, call, walk)

        val today = week(plan).days.first()

        assertEquals(listOf(walk, call, medicine, laundry).map { occurrenceId(it) }, TodayFixtures.ids(today.rows))
        assertEquals(4, today.taskCount)
    }

    @Test
    fun `AC-30 AC-25a a birthday whose time is over is still named on today`() {
        val party = fixedTask("party", LocalTime(9, 0), title = "Mormors kaffe").copy(type = TaskType.BIRTHDAY)

        assertEquals(listOf("Mormors kaffe"), week(TodayFixtures.shownToday(party)).days.first().birthdays)
    }

    @Test
    fun `AC-30 hides the task count while the Tasks per day detail is off`() {
        val off = ViewSettingsDto(week = WeekDetailsDto(tasksPerDay = false))
        val plan = plan(listOf(laundry), listOf(occurrenceOf(laundry, THURSDAY)), viewSettings = off)

        assertTrue(week(plan).days.all { it.taskCount == null })
    }

    @Test
    fun `AC-30 shows each day's load as room left full or over`() {
        // Wednesday: school 3 + 2 = 5 of 8 points. Thursday: 4 x 2 = 8 of 8.
        // Friday: 5 x 2 = 10 of 8.
        val wed = chores("wed", 1)
        val thu = chores("thu", 4)
        val fri = chores("fri", 5)
        val occurrences =
            wed.map { occurrenceOf(it, WEDNESDAY) } +
                thu.map { occurrenceOf(it, THURSDAY) } +
                fri.map { occurrenceOf(it, FRIDAY) }

        val days = week(plan(wed + thu + fri, occurrences)).days.associateBy { it.date }

        assertEquals(LoadLevel.ROOM_LEFT, days.getValue(WEDNESDAY).load)
        assertEquals(LoadLevel.FULL, days.getValue(THURSDAY).load)
        assertEquals(LoadLevel.OVER, days.getValue(FRIDAY).load)
    }

    @Test
    fun `AC-30 hides the load while the Day load detail is off`() {
        val off = ViewSettingsDto(week = WeekDetailsDto(dayLoad = false))
        val plan = plan(listOf(laundry), listOf(occurrenceOf(laundry, THURSDAY)), viewSettings = off)

        assertTrue(week(plan).days.all { it.load == null })
    }

    @Test
    fun `AC-30 shows no load without plan settings`() {
        val plan = plan(listOf(laundry), listOf(occurrenceOf(laundry, THURSDAY)), withSettings = false)

        assertTrue(week(plan).days.all { it.load == null })
    }

    @Test
    fun `AC-30 shows birthdays by name on their day`() {
        val plan =
            plan(
                listOf(birthday, laundry),
                listOf(occurrenceOf(birthday, SATURDAY), occurrenceOf(laundry, SATURDAY)),
            )

        val days = week(plan).days.associateBy { it.date }

        assertEquals(listOf("Mors fødselsdag"), days.getValue(SATURDAY).birthdays)
        assertEquals(emptyList(), days.getValue(FRIDAY).birthdays)
    }

    @Test
    fun `AC-30 lists each day's Planned tasks and only days in the week`() {
        val plan =
            plan(
                listOf(laundry, dishes, medicine),
                listOf(
                    occurrenceOf(laundry, THURSDAY),
                    occurrenceOf(medicine, THURSDAY),
                    occurrenceOf(dishes, THURSDAY, status = OccurrenceStatus.DONE),
                    occurrenceOf(dishes, YESTERDAY),
                    occurrenceOf(dishes, day(7)),
                ),
            )

        val days = week(plan).days

        assertEquals(
            setOf(occurrenceId(laundry, THURSDAY), occurrenceId(medicine, THURSDAY)),
            days
                .single { it.date == THURSDAY }
                .rows
                .map { it.occurrenceId }
                .toSet(),
        )
        assertEquals(2, days.sumOf { it.rows.size })
    }

    // Hand moves (AC-31)

    /** Drags Wednesday's Anchored medicine to Friday. */
    private fun askToMoveMedicineToFriday(): HandMove.AskUnanchor {
        val plan = plan(listOf(medicine), listOf(occurrenceOf(medicine, WEDNESDAY)))
        val result = WeekModel.drag(plan, occurrenceId(medicine, WEDNESDAY), FRIDAY, afternoon)
        return assertIs<HandMove.AskUnanchor>(result)
    }

    @Test
    fun `AC-31 moves a dragged task by hand to the other day`() {
        // Laundry belongs to Monday's repeat but was moved to Wednesday.
        val moved = occurrenceOf(laundry, WEDNESDAY).copy(repeatDate = day(-1))
        val plan = plan(listOf(laundry), listOf(moved))

        val result = WeekModel.drag(plan, moved.id, FRIDAY, afternoon)

        val expected = Action.MoveByHand("", laundry.id, repeatDate = day(-1), toDate = FRIDAY, toTime = null)
        assertEquals(HandMove.Move(listOf(expected)), result)
    }

    @Test
    fun `AC-31 keeps a fixed-time task at its time on the new day`() {
        val doctor = fixedTask("doctor", LocalTime(10, 30))
        val plan = plan(listOf(doctor), listOf(occurrenceOf(doctor, WEDNESDAY)))

        val result = WeekModel.drag(plan, occurrenceId(doctor, WEDNESDAY), THURSDAY, afternoon)

        val expected = Action.MoveByHand("", doctor.id, WEDNESDAY, THURSDAY, LocalTime(10, 30))
        assertEquals(HandMove.Move(listOf(expected)), result)
    }

    @Test
    fun `AC-31 moves by hand also onto a day over its capacity`() {
        // Thursday already holds 6 tasks of 2 points: 12 of 8 points, 6 of 6 tasks.
        val full = chores("thu", 6)
        val plan =
            plan(
                full + laundry,
                full.map { occurrenceOf(it, THURSDAY) } + occurrenceOf(laundry, WEDNESDAY),
            )

        val result = WeekModel.drag(plan, occurrenceId(laundry, WEDNESDAY), THURSDAY, afternoon)

        val expected = Action.MoveByHand("", laundry.id, WEDNESDAY, THURSDAY, null)
        assertEquals(HandMove.Move(listOf(expected)), result)
    }

    @Test
    fun `AC-31 asks to unanchor an Anchored task instead of moving it`() {
        val plan = plan(listOf(medicine), listOf(occurrenceOf(medicine, WEDNESDAY)))

        val result = WeekModel.drag(plan, occurrenceId(medicine, WEDNESDAY), FRIDAY, afternoon)

        val ask = assertIs<HandMove.AskUnanchor>(result)
        assertEquals(medicine.id, ask.taskId)
    }

    @Test
    fun `AC-31 sends Unanchor and then the move when the user says yes`() {
        val ask = askToMoveMedicineToFriday()

        assertEquals(
            listOf(
                Action.Unanchor("", medicine.id),
                Action.MoveByHand("", medicine.id, WEDNESDAY, FRIDAY, LocalTime(20, 0)),
            ),
            ask.answer(unanchor = true),
        )
    }

    @Test
    fun `AC-31 leaves an Anchored task where it is when the user says no`() {
        val ask = askToMoveMedicineToFriday()

        assertEquals(emptyList(), ask.answer(unanchor = false))
    }

    @Test
    fun `AC-31 does nothing when a task is dropped on its own day`() {
        val plan = plan(listOf(laundry), listOf(occurrenceOf(laundry, WEDNESDAY)))

        assertEquals(HandMove.NoMove, WeekModel.drag(plan, occurrenceId(laundry, WEDNESDAY), WEDNESDAY, afternoon))
    }

    @Test
    fun `AC-31 does nothing for a task that is no longer Planned`() {
        val plan = plan(listOf(laundry), listOf(occurrenceOf(laundry, WEDNESDAY, status = OccurrenceStatus.DONE)))

        assertEquals(HandMove.NoMove, WeekModel.drag(plan, occurrenceId(laundry, WEDNESDAY), FRIDAY, afternoon))
    }

    @Test
    fun `AC-31 does nothing for a task that is not in the plan`() {
        val plan = plan(listOf(laundry), listOf(occurrenceOf(laundry, WEDNESDAY)))

        assertEquals(HandMove.NoMove, WeekModel.drag(plan, "occ-gone", FRIDAY, afternoon))
    }

    @Test
    fun `AC-31 does not move a task to a day before today`() {
        val plan = plan(listOf(laundry), listOf(occurrenceOf(laundry, WEDNESDAY)))

        assertEquals(HandMove.NoMove, WeekModel.drag(plan, occurrenceId(laundry, WEDNESDAY), YESTERDAY, afternoon))
    }
}
