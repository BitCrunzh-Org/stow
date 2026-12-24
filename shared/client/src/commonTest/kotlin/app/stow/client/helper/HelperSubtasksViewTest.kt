package app.stow.client.helper

import app.stow.api.SubtaskDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.client.helper.HelperPlanFixtures.occurrence
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.client.helper.HelperTaskAction.TICK
import app.stow.client.views.SubtaskProgress
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Slice 005 T-29 (AC-47, with AC-22; slice 006 AC-3, AC-3a and AC-12): the subtasks in the helper's plan, at noon on
 * Monday 14 December. Pure, from the helper's plan and connection.
 *
 * API, package `app.stow.client.helper`:
 * - `HelperOpenedTask` gains `subtasksDone: Set<String>`, the ids of the task's own subtasks that are ticked for the
 *   time it is opened at; empty for `Later`. The list is `task.subtasks`
 * - `HelperTaskAction` gains `TICK`: the helper may tick (`HelperAction.MARK_SUBTASK`), the task has subtasks, and the
 *   server would take it, which is while the time is planned or missed. One that waits or is over cannot be ticked
 * - `HelperTaskRow` gains `progress: SubtaskProgress?`, that of the phone; null without subtasks and while the user
 *   has "Vis fremskridt for delopgaver" off, which is for the whole app (slice 006 AC-12)
 *
 * Reading: a missed time in the helper's plan is from today, so it is never too late to tick it.
 */
class HelperSubtasksViewTest {
    private val now = Now(TODAY, LocalTime(12, 0))
    private val laundry =
        task("laundry").copy(subtasks = listOf(SubtaskDto("s1", "Sortere"), SubtaskDto("s2", "Vaske")))
    private val without = task("without")

    /** "gone" is no longer in the list of the task. */
    private val done = listOf("gone", "s2")

    private val planned = plan(listOf(laundry), listOf(occurrence(laundry).copy(subtasksDone = done)))
    private val waiting =
        plan(listOf(laundry), emptyList())
            .copy(waiting = listOf(HelperWaitingDto(laundry.id, TODAY, null, null, subtasksDone = done)))
    private val expired =
        HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED).let { why ->
            val over = HelperExpiredDto(laundry.id, TODAY, TODAY, why, null, subtasksDone = done)
            plan(listOf(laundry), emptyList()).copy(expired = listOf(over))
        }

    private fun HelperPlan.open(
        taskId: String = laundry.id,
        repeatDate: LocalDate? = TODAY,
    ) = assertNotNull(HelperTasksView.opened(this, taskId, repeatDate, now))

    @Test
    fun `AC-47 an opened task has the ticks of the time it is opened at wherever that is`() {
        listOf(planned, waiting, expired).forEach { assertEquals(setOf("s2"), it.open().subtasksDone, "${it.open()}") }

        val both = planned.occurrences + occurrence(laundry, date = TOMORROW).copy(subtasksDone = listOf("s1"))
        assertEquals(setOf("s1"), plan(listOf(laundry), both).open(repeatDate = TOMORROW).subtasksDone)

        val later = laundry.copy(date = LocalDate(2027, 3, 1))
        assertEquals(emptySet(), plan(listOf(later), emptyList()).open(repeatDate = null).subtasksDone)
    }

    @Test
    fun `AC-47 AC-22 ticking needs the right to mark and a task with subtasks that is not over`() {
        fun HelperPlan.canTick(
            permission: Permission = Permission.MARK,
            taskId: String = laundry.id,
        ): Boolean {
            val may = HelperPlanFixtures.connection(ConnectionState.CONNECTED).copy(permissions = listOf(permission))
            return TICK in HelperTaskActions.allowed(open(taskId), may)
        }

        fun at(status: OccurrenceStatus) = plan(listOf(laundry), listOf(occurrence(laundry, status)))
        val expected =
            mapOf(
                OccurrenceStatus.PLANNED to true,
                OccurrenceStatus.MISSED to true,
                OccurrenceStatus.DONE to false,
                OccurrenceStatus.SKIPPED to false,
            )
        assertEquals(expected, expected.mapValues { (status, _) -> at(status).canTick() })
        assertEquals(listOf(false, false), listOf(waiting, expired).map { it.canTick() }, "it is not in the plan")
        assertEquals(false, planned.canTick(Permission.EDIT_ALL), "changing the list is not ticking")
        assertEquals(false, plan(listOf(without)).canTick(taskId = without.id), "there is nothing to tick")
    }

    @Test
    fun `AC-47 a row in Plan says how far the subtasks are unless the user has turned that off`() {
        fun HelperPlan.progress(): SubtaskProgress? {
            val today = HelperPlanView.days(this, now).first()
            return today.tasks.single().progress
        }

        assertEquals(SubtaskProgress(done = 1, total = 2), planned.progress())
        assertNull(plan(listOf(without)).progress())
        val off = planned.copy(viewSettings = planned.viewSettings.copy(subtaskProgress = false))
        assertNull(off.progress())
    }
}
