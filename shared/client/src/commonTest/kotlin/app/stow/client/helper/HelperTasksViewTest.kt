package app.stow.client.helper

import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperProposalDto
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.client.helper.HelperPlanFixtures.occurrence
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.client.views.ExpiredReason
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskType
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Slice 005 T-13, first part (AC-27, AC-20): the lists of the Tasks area, worked out from [HelperPlan] alone.
 *
 * API chosen here. `HelperPlan` gains `expired: List<HelperExpiredDto>`: `(taskId, repeatDate, date, reason:
 * HelperMoveReasonDto, overrides)`. In `app.stow.client.helper`:
 * - `HelperTasksView.lists(plan: HelperPlan, now: Now, filter: HelperTaskFilter = HelperTaskFilter()): HelperTaskLists`
 * - `HelperTaskFilter(types: Set<TaskType>, priorities: Set<Priority>)`, both empty by default, which lets all through
 * - `HelperTaskLists(repeating: List<HelperListedTask>, single: List<HelperListedTask>,
 *   waiting: List<HelperWaitingTask>?, expired: List<HelperExpiredTask>)`
 * - `HelperListedTask(task: HelperTaskDto, title, energy, next: HelperTaskRow?, day: LocalDate?, waits: Boolean)`
 * - `HelperWaitingTask(task, repeatDate, title, waitingSince)`, `HelperExpiredTask(task, repeatDate, title, date,
 *   reason: ExpiredReason)`; a title is the one changed for this time, but a series in the list keeps its own
 *
 * Readings:
 * - `next` of a series is its first occurrence still to be done, also when not marked yet. That of a single task is
 *   its occurrence, so one done today stays until the day is over; one that is over or expired is left out.
 * - `day` is that of `next`, or the task's own date when it is after the look-ahead limit; else null.
 * - A single task that waits is in the list with `waits`. Without the permission nothing tells it from one that is
 *   over, so it is left out: showing it without a day would say that it waits (AC-20).
 * - The expired list needs no permission: *Helpers* names statistics, move history and the waiting list only.
 *
 * T-16 (AC-13): `HelperTaskLists` gains `proposals: List<HelperProposalDto>`, the tasks that wait for the user's
 * approval, in the plan's order, which is oldest first. They are in no other list. The filter holds for them as it
 * does in every list, and they need no permission: the helper wrote them.
 */
class HelperTasksViewTest {
    private val now = Now(TODAY, LocalTime(12, 0))
    private val later = LocalDate(2027, 3, 1)

    private fun HelperPlan.lists(by: HelperTaskFilter = HelperTaskFilter()) = HelperTasksView.lists(this, now, by)

    private fun daily(
        id: String,
        time: LocalTime? = null,
    ) = task(id, time).copy(repeat = RepeatRuleDto.Daily)

    private fun waiting(
        task: HelperTaskDto,
        since: LocalDateTime?,
    ) = HelperWaitingDto(task.id, TODAY, since, overrides = null)

    private fun expired(
        task: HelperTaskDto,
        day: Int,
        kind: HelperMoveReasonKind = HelperMoveReasonKind.DONE_BY_PASSED,
        nextDate: LocalDate? = null,
    ) = LocalDate(2026, 12, day).let {
        HelperExpiredDto(task.id, it, it, HelperMoveReasonDto(kind, nextDate), overrides = null)
    }

    private fun ids(tasks: List<HelperListedTask>) = tasks.map { it.task.id }

    @Test
    fun `AC-27 a series stands once with its first time that is still to be done`() {
        val medicine = daily("medicine", LocalTime(8, 0))
        val walk = daily("walk")
        val yearly = task("yearly").copy(repeat = RepeatRuleDto.Yearly)
        val occurrences =
            listOf(
                occurrence(walk, date = TOMORROW),
                occurrence(walk, OccurrenceStatus.DONE),
                occurrence(medicine, date = TOMORROW),
                occurrence(medicine),
            )

        val lists = plan(listOf(yearly, walk, medicine), occurrences).lists()

        assertEquals(listOf("medicine", "walk", "yearly"), ids(lists.repeating), "in the order of their next day")
        assertEquals(listOf(TODAY, TOMORROW, null), lists.repeating.map { it.day })
        assertEquals(HelperTaskStatus.NOT_MARKED, lists.repeating[0].next?.status)
        assertEquals(emptyList(), lists.single)
    }

    @Test
    fun `AC-27 a single task is in the list until it is over`() {
        val doneToday = task("done")
        val moved = task("moved")
        val beyond = task("beyond").copy(date = later)
        val over = task("over").copy(date = LocalDate(2026, 12, 1))
        val gone = task("gone")
        val movedFar = task("moved far")
        val occurrences =
            listOf(
                occurrence(doneToday, OccurrenceStatus.DONE),
                occurrence(moved).copy(date = TOMORROW),
                occurrence(movedFar).copy(date = later),
            )

        val plan = plan(listOf(beyond, over, moved, movedFar, gone, doneToday), occurrences)
        val single = plan.copy(expired = listOf(expired(gone, day = 13))).lists().single

        assertEquals(listOf("done", "moved", "beyond", "moved far"), ids(single))
        assertEquals(listOf(TODAY, TOMORROW, later, later), single.map { it.day })
        assertEquals(HelperTaskStatus.DONE, single.first().next?.status)
    }

    @Test
    fun `AC-20 waiting tasks are listed longest first and without the permission not at all`() {
        val tasks = listOf(task("a"), task("b"), task("c"))
        val since = listOf(null, LocalDateTime(2026, 12, 13, 22, 0), LocalDateTime(2026, 12, 11, 22, 0))
        val plan = plan(tasks, emptyList()).copy(waiting = tasks.zip(since, ::waiting))

        val lists = plan.lists()
        assertEquals(listOf("c", "b", "a"), assertNotNull(lists.waiting).map { it.task.id })
        assertEquals(since[2], lists.waiting?.first()?.waitingSince)
        assertEquals(setOf("a", "b", "c"), ids(lists.single).toSet())
        assertTrue(lists.single.all { it.waits && it.day == null })

        val without = plan.copy(waiting = null, moves = null).lists()
        assertNull(without.waiting)
        assertEquals(emptyList(), without.single)
    }

    @Test
    fun `AC-27 the expired list is newest first with the reasons and needs no permission`() {
        val series = daily("series")
        val form = task("form")
        val nearNext = expired(series, 12, HelperMoveReasonKind.NEAR_NEXT_REPEAT, TOMORROW)
        val arrived = expired(series, 10, HelperMoveReasonKind.NEXT_REPEAT_ARRIVED)
        val plan =
            plan(listOf(series, form), emptyList())
                .copy(expired = listOf(arrived, nearNext, expired(form, 11)), waiting = null, moves = null)

        val expired = plan.lists().expired

        assertEquals(
            listOf(
                "series" to ExpiredReason.NearNextRepeat(TOMORROW),
                "form" to ExpiredReason.DoneByPassed,
                "series" to ExpiredReason.NextRepeatArrived,
            ),
            expired.map { it.task.id to it.reason },
        )
        assertEquals(LocalDate(2026, 12, 12), expired.first().date)
    }

    @Test
    fun `AC-27 the filter by type and priority holds in every list`() {
        val tasks =
            listOf("series", "single", "waits", "gone").flatMap { name ->
                val match = task("$name match", priority = Priority.HIGH).copy(type = TaskType.APPOINTMENT)
                val repeat = if (name == "series") RepeatRuleDto.Daily else RepeatRuleDto.None
                val wrongType = match.copy(id = "$name type", type = TaskType.HOUSEHOLD)
                listOf(match, wrongType, match.copy(id = "$name priority", priority = Priority.LOW))
                    .map { it.copy(repeat = repeat) }
            }
        val gone = tasks.drop(9).map { expired(it, 12) }
        val plan =
            plan(tasks, tasks.take(6).map { occurrence(it) })
                .copy(waiting = tasks.slice(6..8).map { waiting(it, null) }, expired = gone)

        val lists = plan.lists(HelperTaskFilter(setOf(TaskType.APPOINTMENT), setOf(Priority.HIGH)))

        assertEquals(listOf("series match"), ids(lists.repeating))
        assertEquals(setOf("single match", "waits match"), ids(lists.single).toSet())
        assertEquals(listOf("waits match"), lists.waiting?.map { it.task.id })
        assertEquals(listOf("gone match"), lists.expired.map { it.task.id })
    }

    @Test
    fun `AC-13 tasks that wait for approval are oldest first in a list of their own that the filter holds for`() {
        val asked =
            listOf(
                task("z").copy(date = later, type = TaskType.APPOINTMENT),
                task("b").copy(type = TaskType.HOUSEHOLD),
                task("a").copy(date = TOMORROW, type = TaskType.APPOINTMENT),
            )
        val madeAt = Instant.parse("2026-12-14T09:00:00Z")
        val proposals = asked.mapIndexed { index, wanted -> HelperProposalDto(index + 1L, madeAt, wanted) }
        val without = plan(listOf(task("planned"))).copy(waiting = null, moves = null)
        val plan = without.copy(askFirst = true, proposals = proposals)

        assertEquals(without.lists().copy(proposals = proposals), plan.lists())
        assertEquals(emptyList(), without.lists().proposals)

        val appointments = plan.lists(HelperTaskFilter(types = setOf(TaskType.APPOINTMENT)))
        assertEquals(listOf("z", "a"), appointments.proposals.map { it.task.id })
    }
}
