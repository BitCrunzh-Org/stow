package app.stow.client.helper

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.client.helper.HelperPlanFixtures.occurrence
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.client.helper.HelperTaskAction.DONE
import app.stow.client.helper.HelperTaskAction.MOVE
import app.stow.client.helper.HelperTaskAction.SKIP
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Slice 005 T-14, first part (AC-22, AC-24, AC-31, AC-32, AC-34): what a helper can do with an opened task, at noon
 * on Monday 14 December. Pure, from the helper's plan and connection.
 *
 * API chosen here, package `app.stow.client.helper`. [HelperOpenedTask] gains `repeatDate: LocalDate?`: that of the
 * time it is opened at, also when it was opened without one, and null for `Later`. Then:
 * - `enum class HelperTaskAction { MOVE, DONE, SKIP }`
 * - `object HelperTaskActions` with `allowed(opened: HelperOpenedTask, connection: HelperConnectionResponse):
 *   Set<HelperTaskAction>`, `undoable(plan: HelperPlan, opened, connection): Set<Long>` (ids of its moves) and
 *   `move(opened, toDate: LocalDate, toTime: LocalTime?, now: Now): List<Action>`, with blank ids and empty when
 *   there is nothing to do
 * - `object HelperDayRoom` with `fullDay(plan: HelperPlan, opened, toDate: LocalDate): HelperFullDay?`, null when
 *   there is room or nothing is known of the day; `HelperFullDay(partlyPrivate: Boolean, nextWithRoom: LocalDate?)`
 *
 * Readings:
 * - A day is full for a task when its points or its number would go over a limit with the task on it, as in the
 *   planner's `hasRoom`. That is not `DayLevelDto.FULL`, which starts at 80 %.
 * - A task still to be done on the day it goes to is already in that day's load, so a new time there gives no notice.
 * - The day suggested is after the one chosen, is not the task's own, and is not after its Done by unless the chosen
 *   one is. Busy hours are not looked at, only the two limits.
 * - An expired task is planned again first, as the server moves none that is expired. A cancelled one cannot be.
 * - Done and Skip are for tasks in the plan and waiting ones. The phone has neither in its expired list, and the
 *   helper's plan does not tell how late a task can be marked.
 * - A move can be undone while a time of the task is where it put it, as in `Planner.undoMoves`.
 */
class HelperTaskActionsTest {
    private val now = Now(TODAY, LocalTime(12, 0))
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val nine = LocalTime(9, 0)
    private val laundry = task("laundry")
    private val dentist = task("dentist", nine)

    private fun may(vararg permissions: Permission) =
        HelperPlanFixtures.connection(ConnectionState.CONNECTED).copy(permissions = permissions.toList())

    private val mayAll = may(Permission.SEE_PLAN, Permission.MOVE_TASKS, Permission.MARK)

    private fun HelperPlan.open(
        task: HelperTaskDto,
        repeatDate: LocalDate? = TODAY,
    ) = assertNotNull(HelperTasksView.opened(this, task.id, repeatDate, now))

    private fun waiting(task: HelperTaskDto) =
        plan(listOf(task), emptyList()).copy(waiting = listOf(HelperWaitingDto(task.id, TODAY, null, null)))

    private fun expired(
        task: HelperTaskDto,
        why: HelperMoveReasonKind = HelperMoveReasonKind.DONE_BY_PASSED,
    ) = plan(listOf(task), emptyList())
        .copy(expired = listOf(HelperExpiredDto(task.id, TODAY, TODAY, HelperMoveReasonDto(why), null)))

    @Test
    fun `AC-22 AC-32 AC-34 each action needs its own permission and a task it still fits`() {
        fun actions(status: OccurrenceStatus) = plan(listOf(laundry), listOf(occurrence(laundry, status))).open(laundry)
        val planned = actions(OccurrenceStatus.PLANNED)
        assertEquals(setOf(MOVE, DONE, SKIP), HelperTaskActions.allowed(planned, mayAll))
        assertEquals(setOf(MOVE), HelperTaskActions.allowed(planned, may(Permission.MOVE_TASKS)))
        assertEquals(setOf(DONE, SKIP), HelperTaskActions.allowed(planned, may(Permission.MARK)))
        val anchored = laundry.copy(anchored = true)
        val expected =
            mapOf<HelperOpenedTask, Set<HelperTaskAction>>(
                actions(OccurrenceStatus.MISSED) to setOf(MOVE, DONE, SKIP),
                actions(OccurrenceStatus.DONE) to emptySet(),
                actions(OccurrenceStatus.SKIPPED) to emptySet(),
                waiting(laundry).open(laundry, null) to setOf(MOVE, DONE, SKIP),
                expired(laundry).open(laundry) to setOf(MOVE),
                plan(listOf(anchored)).open(anchored) to setOf(DONE, SKIP),
                expired(anchored).open(anchored) to emptySet(),
                expired(laundry, HelperMoveReasonKind.NEAR_NEXT_REPEAT).open(laundry) to emptySet(),
            )
        expected.forEach { (opened, actions) ->
            assertEquals(actions, HelperTaskActions.allowed(opened, mayAll), "$opened")
        }
    }

    @Test
    fun `AC-31 a move keeps the time unless another is chosen and a task open for the day has none`() {
        fun move(
            task: HelperTaskDto,
            to: LocalDate,
            time: LocalTime?,
        ) = HelperTaskActions.move(plan(listOf(task)).open(task), to, time, now)
        val ten = LocalTime(10, 0)

        assertEquals(listOf(Action.MoveByHand("", "dentist", TODAY, TOMORROW, nine)), move(dentist, TOMORROW, null))
        assertEquals(listOf(Action.MoveByHand("", "dentist", TODAY, TODAY, ten)), move(dentist, TODAY, ten))
        assertEquals(listOf(Action.MoveByHand("", "laundry", TODAY, TOMORROW, null)), move(laundry, TOMORROW, ten))
        assertEquals(emptyList(), move(dentist, TODAY, null), "it is there already")
        assertEquals(emptyList(), move(laundry, LocalDate(2026, 12, 13), null), "that day is over")
    }

    @Test
    fun `AC-31 a waiting task is placed at its own time and an expired one is planned again first`() {
        val place = Action.MoveByHand("", "dentist", TODAY, TOMORROW, nine)
        // Opened from the list of all tasks, which does not say which time of it waits.
        val waits = waiting(dentist).open(dentist, null)
        assertEquals(listOf<Action>(place), HelperTaskActions.move(waits, TOMORROW, null, now))

        val again = Action.ReplanExpired("", "dentist", TODAY)
        val expired = expired(dentist).open(dentist)
        assertEquals(listOf(again, place), HelperTaskActions.move(expired, TOMORROW, null, now))
    }

    private fun day(
        date: LocalDate,
        energy: Int,
        tasks: Int = 2,
        privateTasks: Int = 0,
        level: DayLevelDto = DayLevelDto.ROOM_LEFT,
    ) = HelperDayDto(date, energy, 8, privateTasks, tasks, 6, privateTasks, level)

    private fun HelperPlan.fullDay(
        task: HelperTaskDto,
        to: LocalDate,
    ) = HelperDayRoom.fullDay(this, open(task), to)

    @Test
    fun `AC-31 a day is full when the task itself would go over the points or the number of tasks`() {
        fun fullWith(
            tomorrow: HelperDayDto,
            points: Int,
        ): Boolean {
            val task = laundry.copy(energy = points)
            return plan(listOf(task)).copy(days = listOf(day(TODAY, 0), tomorrow)).fullDay(task, TOMORROW) != null
        }
        assertEquals(false, fullWith(day(TOMORROW, 7, level = DayLevelDto.FULL), points = 1), "8 of 8 is not over")
        assertEquals(true, fullWith(day(TOMORROW, 6), points = 3), "9 of 8 is over")
        assertEquals(false, fullWith(day(TOMORROW, 0, tasks = 5), points = 1), "the sixth of 6 tasks")
        assertEquals(true, fullWith(day(TOMORROW, 0, tasks = 6), points = 1), "the seventh of 6 tasks")

        val small = occurrence(laundry).copy(overrides = OccurrenceOverridesDto(energy = 1))
        val once = plan(listOf(laundry), listOf(small)).copy(days = listOf(day(TODAY, 1), day(TOMORROW, 7)))
        assertNull(once.fullDay(laundry, TOMORROW), "it takes 1 point this time")
    }

    @Test
    fun `AC-31 a full day says whether private tasks are part of it and the next day with room`() {
        val busy = listOf(day(TODAY, 8), day(TOMORROW, 8, privateTasks = 1), day(wednesday, 7), day(thursday, 6))
        val plan = plan(listOf(laundry)).copy(days = busy)

        assertEquals(HelperFullDay(partlyPrivate = true, nextWithRoom = thursday), plan.fullDay(laundry, TOMORROW))
        assertEquals(HelperFullDay(partlyPrivate = false, nextWithRoom = thursday), plan.fullDay(laundry, wednesday))
        assertNull(plan.fullDay(laundry, TODAY), "it is in the load of its own day already")
        assertNull(plan.fullDay(laundry, LocalDate(2027, 1, 30)), "nothing is known of that day")
        // A waiting task is in no day's load.
        val waits = waiting(laundry).copy(days = busy)
        assertEquals(HelperFullDay(partlyPrivate = false, nextWithRoom = thursday), waits.fullDay(laundry, TODAY))
    }

    @Test
    fun `AC-31 the day suggested is not the one the task is on nor after its Done by`() {
        val days = listOf(day(TODAY, 2), day(TOMORROW, 8), day(wednesday, 2), day(thursday, 2))
        val onWednesday = listOf(occurrence(laundry).copy(date = wednesday))
        val moved = plan(listOf(laundry), onWednesday).copy(days = days)
        assertEquals(thursday, moved.fullDay(laundry, TOMORROW)?.nextWithRoom)

        val due = laundry.copy(doneBy = TOMORROW)
        assertEquals(HelperFullDay(false, null), plan(listOf(due)).copy(days = days).fullDay(due, TOMORROW))
        val overdue = laundry.copy(doneBy = LocalDate(2026, 12, 13))
        assertEquals(wednesday, expired(overdue).copy(days = days).fullDay(overdue, TOMORROW)?.nextWithRoom)
    }

    private fun moved(
        id: Long,
        to: MoveTargetDto,
        task: HelperTaskDto = laundry,
    ) = Instant.parse("2026-12-13T08:00:00Z").let {
        val why = HelperMoveReasonDto(HelperMoveReasonKind.AUTOMATIC)
        HelperMoveDto(id, task.id, LocalDate(2026, 12, 12), null, to, why, ActorDto.PLANNER, it + id.minutes)
    }

    @Test
    fun `AC-24 AC-32 a move can be undone while the task is where it put it and the helper may move it`() {
        val slots = listOf(LocalDate(2026, 12, 13), TODAY).map { MoveTargetDto.Slot(it, null) }
        val moves = (slots + MoveTargetDto.Waiting + MoveTargetDto.Cancelled).mapIndexed { i, to -> moved(i + 1L, to) }

        fun HelperPlan.undoable(
            by: Permission = Permission.MOVE_TASKS,
            task: HelperTaskDto = laundry,
        ): Set<Long> {
            val plan = copy(moves = moves + moved(9, slots[1], dentist))
            return HelperTaskActions.undoable(plan, plan.open(task), may(by, Permission.SEE_HISTORY))
        }

        assertEquals(setOf(2L), plan(listOf(laundry)).undoable())
        assertEquals(emptySet(), plan(listOf(laundry)).undoable(by = Permission.EDIT_ALL))
        val anchored = laundry.copy(anchored = true)
        assertEquals(emptySet(), plan(listOf(anchored)).undoable(task = anchored))
        assertEquals(setOf(3L), waiting(laundry).undoable())
        val done = plan(listOf(laundry), listOf(occurrence(laundry, OccurrenceStatus.DONE)))
        assertEquals(emptySet(), done.undoable(), "a task that is done stays done")
    }
}
