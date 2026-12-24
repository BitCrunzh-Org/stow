package app.stow.client.helper

import app.stow.api.ActorDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PauseDto
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperBusyDto
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperMoveDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.client.helper.HelperPlanFixtures.occurrence
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.client.views.BusyItem
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskType
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Slice 005 T-6 (AC-24, AC-18): what Plan shows, worked out from [HelperPlan] alone. Pure; time is passed in.
 *
 * API chosen here, package `app.stow.client.helper`:
 * - `object HelperPlanView` with `fun days(plan: HelperPlan, now: Now): List<HelperPlanDay>` and
 *   `fun details(plan: HelperPlan, taskId: String, repeatDate: LocalDate, now: Now): HelperTaskDetails?`, null when
 *   the task is no longer in the plan
 * - `HelperPlanDay(date, isToday, load: HelperDayDto, tasks: List<HelperTaskRow>, busy: List<BusyItem>)`
 * - `HelperTaskRow(taskId, repeatDate, date, time, title, energy, durationMinutes, note, priority, anchored, type,
 *   pictogram, status: HelperTaskStatus, moved, notMoved, lastMove: HelperMove?)`
 * - `enum HelperTaskStatus { PLANNED, NOT_MARKED, DONE, SKIPPED, MISSED }`
 * - `HelperTaskDetails(row: HelperTaskRow, task: HelperTaskDto, history: List<HelperMove>?)`
 * - `HelperMove(id, fromDate, fromTime, to: MoveTargetDto, why: MoveWhy, actor: ActorDto, madeAt)`; [BusyItem] and
 *   [MoveWhy] are the phone's
 *
 * Readings: a Planned task is "not marked yet" from just after its start time. `now` is the user's local time; the
 * plan has no time zone, so the page must say which time that is. Tasks with a time come first, then the others in
 * the order of Today's "Any time"; done and skipped ones keep their place.
 */
class HelperPlanViewTest {
    private val now = Now(TODAY, LocalTime(12, 0))
    private val laundry = task("laundry")

    private fun HelperPlan.today(at: Now = now) = HelperPlanView.days(this, at).first()

    private fun HelperPlan.onlyRow() = today().tasks.single()

    private fun move(
        id: Long,
        from: LocalDate,
        to: MoveTargetDto = MoveTargetDto.Slot(TODAY, null),
        reason: HelperMoveReasonDto = HelperMoveReasonDto(HelperMoveReasonKind.AUTOMATIC),
        actor: ActorDto = ActorDto.PLANNER,
    ) = HelperMoveDto(id, "laundry", from, null, to, reason, actor, Instant.parse("2026-12-13T08:00:00Z") + id.minutes)

    // ---- Days ----

    @Test
    fun `AC-24 today and every day up to the look-ahead limit are shown with their load`() {
        val full = HelperDayDto(TODAY, 7, 8, 2, 5, 6, 1, DayLevelDto.FULL)
        val over = HelperDayDto(TOMORROW, 9, 8, 0, 3, 6, 0, DayLevelDto.OVER)

        val days = HelperPlanView.days(plan().copy(days = listOf(full, over)), now)

        assertEquals(listOf(TODAY to true, TOMORROW to false), days.map { it.date to it.isToday })
        assertEquals(listOf(full, over), days.map { it.load })
    }

    @Test
    fun `AC-24 before the user has plan settings there are no days`() {
        assertEquals(emptyList(), HelperPlanView.days(plan().copy(days = emptyList()), now))
    }

    @Test
    fun `AC-24 each task is on its own day in time order and then those without a time`() {
        val evening = task("a", LocalTime(20, 0))
        val morning = task("b", LocalTime(8, 0))
        val low = task("c", priority = Priority.LOW)
        val high = task("d", priority = Priority.HIGH)
        val dueSoon = task("e").copy(doneBy = TOMORROW)
        val tasks = listOf(evening, morning, low, high, laundry, dueSoon)
        val occurrences =
            tasks.map { occurrence(it) } + occurrence(morning, date = TOMORROW) +
                occurrence(task("gone")) + occurrence(laundry, date = LocalDate(2027, 1, 30))

        val days = HelperPlanView.days(plan(tasks, occurrences), now)

        assertEquals(listOf("b", "a", "d", "e", "laundry", "c"), days[0].tasks.map { it.taskId })
        assertEquals(listOf("b"), days[1].tasks.map { it.taskId })
    }

    @Test
    fun `AC-24 busy time shows on its weekdays in start order except in a pause`() {
        fun busy(
            start: LocalTime,
            end: LocalTime,
            title: String?,
            pauses: List<PauseDto> = emptyList(),
        ) = HelperBusyDto(listOf(TODAY.dayOfWeek, TOMORROW.dayOfWeek), start, end, 2, 30, pauses, title)
        val work = busy(LocalTime(13, 0), LocalTime(15, 0), "Work", listOf(PauseDto(TOMORROW, TOMORROW)))
        val untitled = busy(LocalTime(9, 0), LocalTime(10, 0), title = null)

        val days = HelperPlanView.days(plan().copy(busy = listOf(work, untitled)), now)

        val first = BusyItem(LocalTime(9, 0), LocalTime(10, 0), LocalTime(10, 30), null)
        val second = BusyItem(LocalTime(13, 0), LocalTime(15, 0), LocalTime(15, 30), "Work")
        assertEquals(listOf(listOf(first, second), listOf(first)), days.map { it.busy })
    }

    // ---- A task's row ----

    @Test
    fun `AC-24 a row shows the task and its anchor and picture`() {
        val medicine =
            task("medicine", LocalTime(20, 0), Priority.HIGH)
                .copy(anchored = true, type = TaskType.DAILY_CARE, pictogram = "pill", note = "With water")

        val row = plan(listOf(medicine)).onlyRow()

        assertEquals(listOf(medicine.title, "With water", "pill"), listOf(row.title, row.note, row.pictogram))
        assertEquals(medicine.time, row.time)
        assertEquals(listOf(2, 30), listOf(row.energy, row.durationMinutes))
        assertEquals(TaskType.DAILY_CARE, row.type)
        assertEquals(Priority.HIGH, row.priority)
        assertTrue(row.anchored)
        assertEquals(TODAY, row.repeatDate)
    }

    @Test
    fun `AC-24 values changed for this one time are the ones shown`() {
        val changed = OccurrenceOverridesDto(title = "Towels only", energy = 1, durationMinutes = 10, note = "Short")
        val once = occurrence(laundry).copy(overrides = changed)

        val row = plan(listOf(laundry), listOf(once)).onlyRow()

        assertEquals(listOf("Towels only", "Short"), listOf(row.title, row.note))
        assertEquals(listOf(1, 10), listOf(row.energy, row.durationMinutes))
    }

    @Test
    fun `AC-24 each status is told apart and tasks that left the day are not shown`() {
        val expected =
            mapOf(
                OccurrenceStatus.PLANNED to HelperTaskStatus.PLANNED,
                OccurrenceStatus.DONE to HelperTaskStatus.DONE,
                OccurrenceStatus.SKIPPED to HelperTaskStatus.SKIPPED,
                OccurrenceStatus.MISSED to HelperTaskStatus.MISSED,
            )
        OccurrenceStatus.entries.forEach { status ->
            val rows = plan(listOf(laundry), listOf(occurrence(laundry, status))).today().tasks

            assertEquals(listOfNotNull(expected[status]), rows.map { it.status }, "$status")
        }
    }

    @Test
    fun `AC-24 only a planned task whose time has passed is not marked yet`() {
        val medicine = task("medicine", LocalTime(8, 0))

        fun statusAt(
            time: LocalTime,
            status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        ) = plan(listOf(medicine), listOf(occurrence(medicine, status)))
            .today(Now(TODAY, time))
            .tasks
            .single()
            .status

        assertEquals(HelperTaskStatus.PLANNED, statusAt(LocalTime(8, 0)))
        assertEquals(HelperTaskStatus.NOT_MARKED, statusAt(LocalTime(8, 1)))
        assertEquals(HelperTaskStatus.DONE, statusAt(LocalTime(8, 1), OccurrenceStatus.DONE))
        assertEquals(HelperTaskStatus.PLANNED, plan(listOf(laundry)).onlyRow().status, "no time that can pass")
        val tomorrow = plan(listOf(medicine), listOf(occurrence(medicine, date = TOMORROW)))
        assertEquals(
            HelperTaskStatus.PLANNED,
            HelperPlanView
                .days(tomorrow, now)[1]
                .tasks
                .single()
                .status,
        )
    }

    // ---- Moves ----

    @Test
    fun `AC-24 a moved task is marked with the last move to its day`() {
        val moved = occurrence(laundry).copy(moved = true, notMoved = true)
        val older = move(1, LocalDate(2026, 12, 12))
        val elsewhere = move(3, TODAY, MoveTargetDto.Slot(TOMORROW, null))
        val shown = plan(listOf(laundry), listOf(moved)).copy(moves = listOf(older, move(2, TODAY), elsewhere))

        val row = shown.onlyRow()

        assertTrue(row.moved && row.notMoved)
        assertEquals(2, row.lastMove?.id)
        assertEquals(MoveWhy(MoveReasonKey.AUTOMATIC), row.lastMove?.why)
        assertNull(shown.copy(occurrences = listOf(occurrence(laundry))).onlyRow().lastMove, "not moved")
    }

    @Test
    fun `AC-20 without move history the moved mark stays and says nothing more`() {
        val hidden = plan(listOf(laundry), listOf(occurrence(laundry).copy(moved = true))).copy(moves = null)

        val details = assertNotNull(HelperPlanView.details(hidden, "laundry", TODAY, now))

        assertTrue(details.row.moved)
        assertNull(details.row.lastMove)
        assertNull(details.history)
    }

    @Test
    fun `AC-24 a task opens with its details and its own moves with the newest first`() {
        val byHand = HelperMoveReasonDto(HelperMoveReasonKind.BY_HAND)
        val moves =
            listOf(
                move(1, TODAY),
                move(2, TOMORROW, MoveTargetDto.Waiting, byHand, ActorDto.USER),
                move(3, TODAY).copy(taskId = "other"),
            )
        val shown = plan(listOf(laundry, task("other"))).copy(moves = moves)

        val details = assertNotNull(HelperPlanView.details(shown, "laundry", TODAY, now))

        assertEquals(laundry, details.task)
        assertEquals(shown.today().tasks.single { it.taskId == "laundry" }, details.row)
        val newest =
            HelperMove(
                id = 2,
                fromDate = TOMORROW,
                fromTime = null,
                to = MoveTargetDto.Waiting,
                why = MoveWhy(MoveReasonKey.BY_HAND),
                actor = ActorDto.USER,
                madeAt = moves[1].madeAt,
            )
        assertEquals(newest, details.history?.first())
        assertEquals(listOf(2L, 1L), details.history?.map { it.id })
    }

    @Test
    fun `AC-24 every reason is told and an unknown task that got the room has no name`() {
        val reasons =
            HelperMoveReasonKind.entries.map { HelperMoveReasonDto(it) } +
                HelperMoveReasonDto(HelperMoveReasonKind.NEAR_NEXT_REPEAT, nextDate = TOMORROW) +
                HelperMoveReasonDto(HelperMoveReasonKind.MADE_ROOM_FOR, taskId = "other")
        val moves = reasons.mapIndexed { i, reason -> move(i.toLong(), TODAY, reason = reason) }
        val shown = plan(listOf(laundry, task("other"))).copy(moves = moves)

        val told = assertNotNull(HelperPlanView.details(shown, "laundry", TODAY, now)?.history).reversed()

        assertEquals(reasons.map { it.kind.name }, told.map { it.why.key.name })
        val named = told.map { it.why }.filter { it.nextDate != null || it.madeRoomFor != null }
        val nextRepeat = MoveWhy(MoveReasonKey.NEAR_NEXT_REPEAT, nextDate = TOMORROW)
        assertEquals(listOf(nextRepeat, MoveWhy(MoveReasonKey.MADE_ROOM_FOR, madeRoomFor = "Title other")), named)
    }

    @Test
    fun `AC-19 a task that is gone from the plan has no details`() {
        assertNull(HelperPlanView.details(plan(listOf(laundry)), "private-now", TODAY, now))
        assertFalse(plan().today().tasks.any())
    }
}
