package app.stow.client.helper

import app.stow.api.ActorDto
import app.stow.api.AppViewDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.SubtaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperBusyDto
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.api.planSettingsDto
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.client.helper.HelperPlanFixtures.occurrence
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.client.views.Moves
import app.stow.client.views.NextTask
import app.stow.client.views.SubtaskProgress
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.UserSettings
import app.stow.planner.LoadLevel
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Slice 005 T-17 (AC-25, with AC-10, AC-18, AC-20 and AC-47; slice 003 AC-22, AC-25, AC-30 and AC-35): the helper's
 * plan as the phone's Next, Today and Week take it. Pure, at noon on Monday 14 December 2026.
 *
 * API chosen here, package `app.stow.client.helper`:
 *
 *     object HelperUserView {
 *         fun shownPlan(plan: HelperPlan): ShownPlan
 *         fun today(plan: HelperPlan, now: Now, day: LocalDate = now.date): Today
 *         fun week(plan: HelperPlan, now: Now): Week
 *     }
 *
 * `shownPlan` is for the phone's logic that needs no load: `NextTask`, `Moves.marks`, and the subtasks with their
 * ticks. Its occurrences have the ids of [formOccurrenceId]. `today` and `week` are `TodayModel`'s and `WeekModel`'s,
 * with the load of [HelperPlan.days] and the busy time of [HelperPlan.busy].
 *
 * Readings:
 * - The load level is the server's, so it counts private tasks (AC-18). A day the server gives no load for has none,
 *   and it is not worked out from the shared tasks. The number of tasks on a day of Week, and "Færdige (n)", count the
 *   tasks that are shown, as private ones are left out.
 * - Busy time is always that of [HelperPlan.busy]: [HelperPlan.planSettings] can lack the private blocks.
 * - What the helper's plan does not have is left out: the calendar without plan settings (no waking hours), moved
 *   marks without the move history ([HelperPlan.moves] null; `moved` alone does not say that Stow did it), and
 *   "Venter (n)" without the waiting list. "Tidligere" holds today's own tasks whose time is over (slice 003 AC-25a).
 * - A postponed reminder is not in the helper's plan, and neither is the grace period without plan settings; Next then
 *   uses the task's own time and duration and the 30 minutes the phone starts with.
 */
class HelperUserViewTest {
    private val now = Now(TODAY, LocalTime(12, 0))
    private val dinner = task("dinner", LocalTime(18, 0))
    private val laundry = task("laundry")
    private val wash = task("wash", priority = Priority.HIGH)
    private val thursday = LocalDate(2026, 12, 17)
    private val settings =
        planSettingsDto("Europe/Copenhagen", UserSettings.DEFAULT, DayLimits.everyDay(DayLimit(8, 6)), emptyList())

    /** Every detail that is worked out from more than the task itself. */
    private val allOn =
        with(ViewSettingsDto()) {
            copy(
                next = next.copy(thenLine = true, doneCount = true, movedMark = true),
                today = today.copy(dayLoad = true, busyTime = true, movedMark = true),
                week = week.copy(dayLoad = true, tasksPerDay = true, busyTime = true, movedMark = true),
            )
        }

    private fun next(
        plan: HelperPlan,
        at: LocalTime = now.time,
    ) = NextTask.of(HelperUserView.shownPlan(plan), Now(TODAY, at))

    private fun day(
        date: LocalDate,
        level: DayLevelDto,
    ) = HelperDayDto(date, 7, 8, 5, 5, 6, 4, level)

    private fun busy(title: String?): HelperBusyDto {
        val mondays = listOf(DayOfWeek.MONDAY)
        return HelperBusyDto(mondays, LocalTime(13, 0), LocalTime(15, 0), 1, 0, emptyList(), title)
    }

    // ---- Next --------------------------------------------------------------------

    @Test
    fun `AC-25 Next is the task the phone would pick among the shared ones with the user's details`() {
        val done = task("done")
        val occurrences = listOf(dinner, laundry, wash).map { occurrence(it) } + occurrence(done, OccurrenceStatus.DONE)
        val plan = plan(listOf(dinner, laundry, wash, done), occurrences)

        val shown = next(plan.copy(viewSettings = allOn))
        assertEquals("wash" to "laundry", shown.task?.taskId to shown.then?.taskId, "High priority first")
        assertEquals(1, shown.doneCount)
        assertEquals(allOn.next, shown.details)
        assertEquals("dinner", next(plan, at = LocalTime(17, 30)).task?.taskId, "it is due in half an hour")

        val plain = next(plan)
        assertNull(plain.then)
        assertNull(plain.doneCount)
        assertNull(next(plan(listOf(done), listOf(occurrence(done, OccurrenceStatus.DONE)))).task)
    }

    @Test
    fun `AC-25 Next keeps a task as long as the user's own grace period when the helper has it`() {
        val plan = plan(listOf(dinner))
        val short = plan.copy(planSettings = settings.copy(gracePeriodMinutes = 15))
        val long = plan.copy(planSettings = settings.copy(gracePeriodMinutes = 90))

        fun HelperPlan.at(minute: Int) = next(this, LocalTime(19, minute)).task?.taskId
        // Dinner is at 18:00 and takes 30 minutes.
        assertNull(short.at(0))
        assertEquals("dinner", plan.at(0))
        assertNull(plan.at(1))
        assertEquals("dinner", long.at(30))
    }

    // ---- Today -------------------------------------------------------------------

    @Test
    fun `AC-25 Today has the user's groups and details with the values changed for one time`() {
        val tooth = task("tooth", LocalTime(8, 0))
        val occurrences =
            listOf(
                occurrence(dinner).copy(overrides = OccurrenceOverridesDto(title = "Pizza", energy = 1)),
                occurrence(laundry),
                occurrence(tooth, OccurrenceStatus.DONE),
                occurrence(wash, date = TOMORROW),
            )
        val plan = plan(listOf(dinner, laundry, wash, tooth), occurrences).copy(viewSettings = allOn)

        val today = HelperUserView.today(plan, now)
        val pizza = today.withTime.single()
        assertEquals(listOf("Pizza", 1), listOf(pizza.title, pizza.energy))
        assertEquals(formOccurrenceId("dinner", TODAY), pizza.occurrenceId)
        assertEquals(listOf("laundry"), today.anyTime.map { it.taskId })
        assertEquals(listOf("tooth"), today.done.map { it.taskId })
        assertEquals(emptyList(), today.earlierNotMarked)
        assertEquals(allOn.today, today.details)

        val tomorrow = HelperUserView.today(plan, now, TOMORROW)
        assertEquals(TOMORROW to listOf("wash"), tomorrow.day to tomorrow.anyTime.map { it.taskId })
    }

    @Test
    fun `AC-25 slice 003 AC-25a Today has the tasks whose time is over in Tidligere and Week still has them`() {
        val tooth = task("tooth", LocalTime(8, 0))
        val plan = plan(listOf(dinner, tooth))

        val today = HelperUserView.today(plan, now)
        assertEquals(listOf("tooth"), today.earlierNotMarked.map { it.taskId })
        assertEquals(listOf("dinner"), today.withTime.map { it.taskId })
        val rows =
            HelperUserView
                .week(plan, now)
                .days
                .first()
                .rows
        assertEquals(listOf("tooth", "dinner"), rows.map { it.taskId })
    }

    @Test
    fun `AC-25 the calendar has the user's waking hours and is left out when the helper does not get them`() {
        val plan = plan(listOf(dinner, laundry)).copy(busy = listOf(busy(null)))
        assertNull(HelperUserView.today(plan, now).calendar, "no waking hours are made up")

        val waking = settings.wakingHours.getValue(DayOfWeek.MONDAY)
        val calendar = assertNotNull(HelperUserView.today(plan.copy(planSettings = settings), now).calendar)
        assertEquals(waking.start to waking.end, calendar.wakingStart to calendar.wakingEnd)
        assertEquals(listOf("dinner"), calendar.fixed.map { it.taskId })
        assertEquals(listOf("laundry"), calendar.openStrip.map { it.taskId })
        assertEquals(listOf(LocalTime(13, 0)), calendar.busy.map { it.start })

        val off = plan.copy(planSettings = settings, viewSettings = ViewSettingsDto(calendarOn = false))
        assertEquals(false, HelperUserView.today(off, now).calendarOn)
    }

    // ---- The load and busy time --------------------------------------------------

    @Test
    fun `AC-18 AC-25 the load is the server's with private tasks and never worked out from the shared ones`() {
        val days = listOf(day(TODAY, DayLevelDto.OVER), day(TOMORROW, DayLevelDto.FULL))
        val withoutSettings = plan(listOf(laundry)).copy(days = days, viewSettings = allOn)

        listOf(withoutSettings, withoutSettings.copy(planSettings = settings)).forEach { plan ->
            assertEquals(LoadLevel.OVER, HelperUserView.today(plan, now).load)
            assertEquals(LoadLevel.FULL, HelperUserView.today(plan, now, TOMORROW).load)
            val loads = HelperUserView.week(plan, now).days.map { it.load }
            // The look-ahead is one day here, so the server says nothing about the other five.
            assertEquals(listOf(LoadLevel.OVER, LoadLevel.FULL) + List(5) { null }, loads)

            val off = with(allOn) { copy(today = today.copy(dayLoad = false), week = week.copy(dayLoad = false)) }
            val hidden = plan.copy(viewSettings = off)
            assertNull(HelperUserView.today(hidden, now).load)
            assertTrue(HelperUserView.week(hidden, now).days.all { it.load == null })
        }
        val room = withoutSettings.copy(days = listOf(day(TODAY, DayLevelDto.ROOM_LEFT)))
        assertEquals(LoadLevel.ROOM_LEFT, HelperUserView.today(room, now).load)
    }

    @Test
    fun `AC-25 busy time shows also without plan settings and with the blocks that are missing in them`() {
        val blocks = listOf(busy(null), busy("Skole").copy(start = LocalTime(8, 0), end = LocalTime(12, 0)))
        val plan = plan().copy(busy = blocks, viewSettings = allOn)

        listOf(plan, plan.copy(planSettings = settings)).forEach {
            assertEquals(listOf("Skole", null), HelperUserView.today(it, now).busy.map { block -> block.title })
            val week = HelperUserView.week(it, now).days.map { day -> day.busy.size }
            assertEquals(listOf(2, 0, 0, 0, 0, 0, 0), week)
        }
        val off = with(allOn) { copy(today = today.copy(busyTime = false), week = week.copy(busyTime = false)) }
        val hidden = plan.copy(planSettings = settings, viewSettings = off)
        assertEquals(emptyList(), HelperUserView.today(hidden, now).busy)
        assertTrue(HelperUserView.week(hidden, now).days.all { it.busy.isEmpty() })
    }

    // ---- Week --------------------------------------------------------------------

    @Test
    fun `AC-25 Week has seven days from today with the shared tasks and their number`() {
        val occurrences = listOf(occurrence(dinner), occurrence(laundry), occurrence(wash, date = thursday))
        val plan = plan(listOf(dinner, laundry, wash), occurrences)

        val week = HelperUserView.week(plan, now)
        assertEquals((0..6).map { TODAY.plus(it, DateTimeUnit.DAY) }, week.days.map { it.date })
        assertEquals(listOf(2, 0, 0, 1, 0, 0, 0), week.days.map { it.taskCount })
        assertEquals(
            listOf("dinner", "laundry"),
            week.days
                .first()
                .rows
                .map { it.taskId },
        )
        assertEquals(plan.viewSettings.week, week.details)
    }

    @Test
    fun `AC-20 AC-25 what waits is counted when the helper may see it and what expired is counted once`() {
        val why = HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED)
        val old = LocalDate(2026, 12, 9)

        fun over(
            task: HelperTaskDto,
            date: LocalDate,
        ) = HelperExpiredDto(task.id, date, date, why, overrides = null)
        val plan =
            // The server gives one that expired today in both lists.
            plan(listOf(dinner, laundry, wash), listOf(occurrence(dinner, OccurrenceStatus.EXPIRED)))
                .copy(
                    waiting = listOf(HelperWaitingDto(wash.id, TODAY, waitingSince = null, overrides = null)),
                    expired = listOf(over(dinner, TODAY), over(laundry, old)),
                )

        fun counts(plan: HelperPlan) = with(HelperUserView.week(plan, now)) { waitingCount to expiredCount }
        assertEquals(1 to 2, counts(plan))
        assertEquals(0 to 2, counts(plan.copy(waiting = null, moves = null)))
    }

    // ---- Marks and subtasks ------------------------------------------------------

    @Test
    fun `AC-20 AC-25 a task Stow moved has its mark only when the helper may see the moves`() {
        fun move(
            task: HelperTaskDto,
            actor: ActorDto,
        ) = HelperMoveDto(
            id = 1,
            taskId = task.id,
            fromDate = LocalDate(2026, 12, 13),
            fromTime = null,
            to = MoveTargetDto.Slot(TODAY, null),
            // Room for a private task: the helper gets no name.
            reason = HelperMoveReasonDto(HelperMoveReasonKind.MADE_ROOM_FOR),
            actor = actor,
            madeAt = Instant.parse("2026-12-13T20:00:00Z"),
        )
        val occurrences = listOf(laundry, wash).map { occurrence(it).copy(moved = true) }
        val plan =
            plan(listOf(laundry, wash), occurrences)
                .copy(moves = listOf(move(laundry, ActorDto.PLANNER), move(wash, ActorDto.USER)), viewSettings = allOn)

        AppViewDto.entries.forEach { view ->
            fun marked(plan: HelperPlan) = Moves.marks(HelperUserView.shownPlan(plan), view).keys
            assertEquals(setOf(formOccurrenceId("laundry", TODAY)), marked(plan), "$view")
            assertEquals(emptySet(), marked(plan.copy(moves = null)), "$view")
            assertEquals(emptySet(), marked(plan.copy(viewSettings = ViewSettingsDto())), "$view has it off")
        }
    }

    @Test
    fun `AC-25 AC-47 the subtasks have the ticks of their own time`() {
        val steps = listOf(SubtaskDto("s1", "Sortere"), SubtaskDto("s2", "Vaske"))
        val withSteps = laundry.copy(subtasks = steps)
        val occurrences =
            listOf(occurrence(withSteps).copy(subtasksDone = listOf("s2")), occurrence(withSteps, date = TOMORROW))
        val shown = HelperUserView.shownPlan(plan(listOf(withSteps), occurrences))

        assertEquals(steps, shown.tasks.single().subtasks)
        assertEquals(SubtaskProgress(done = 1, total = 2), SubtaskProgress.of(shown, "laundry", TODAY))
        assertEquals(SubtaskProgress(done = 0, total = 2), SubtaskProgress.of(shown, "laundry", TOMORROW))
    }
}
