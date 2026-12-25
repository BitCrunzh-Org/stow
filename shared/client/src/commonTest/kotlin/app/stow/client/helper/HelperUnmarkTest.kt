package app.stow.client.helper

import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.occurrence
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.client.store.StoreFixtures
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Slice 003 T-43 (slice 005 AC-49 and AC-22, slice 003 AC-39a): when a helper can take back that a task is done. At
 * noon on Monday 14 December.
 *
 * API (chosen here): `HelperTaskActions.canUnmark(plan: HelperPlan, opened: HelperOpenedTask, connection, now: Now):
 * Boolean`. `allowed` stays as it is, so an opened task that is done has no new button.
 *
 * Reading: how late a task can be marked is in the user's plan settings, which not every helper gets. Without them
 * the server is asked, and says no when it is too late.
 */
class HelperUnmarkTest {
    private val now = Now(TODAY, LocalTime(12, 0))
    private val laundry = task("laundry")

    private fun may(vararg permissions: Permission) =
        HelperPlanFixtures.connection(ConnectionState.CONNECTED).copy(permissions = permissions.toList())

    private val mayMark = may(Permission.SEE_PLAN, Permission.MARK)

    private fun planWith(
        status: OccurrenceStatus,
        date: LocalDate = TODAY,
    ) = plan(listOf(laundry), listOf(occurrence(laundry, status, date)))

    private fun HelperPlan.canUnmark(connection: HelperConnectionResponse = mayMark): Boolean {
        val opened = HelperTasksView.opened(this, laundry.id, occurrences.single().repeatDate, now)
        return HelperTaskActions.canUnmark(this, assertNotNull(opened), connection, now)
    }

    @Test
    fun `AC-22 AC-49 a done task can be unmarked by a helper who may mark tasks`() {
        val done = planWith(OccurrenceStatus.DONE)
        assertEquals(true, done.canUnmark())
        assertEquals(false, done.canUnmark(may(Permission.SEE_PLAN, Permission.MOVE_TASKS, Permission.EDIT_ALL)))
    }

    @Test
    fun `AC-39a AC-49 only a done task can be unmarked`() {
        val others = listOf(OccurrenceStatus.PLANNED, OccurrenceStatus.MISSED, OccurrenceStatus.SKIPPED)
        assertEquals(emptyList(), others.filter { planWith(it).canUnmark() })
    }

    @Test
    fun `AC-39a AC-49 the limit for late marking counts when the plan has it`() {
        fun daysAgo(days: Int) = planWith(OccurrenceStatus.DONE, TODAY.minus(days, DateTimeUnit.DAY))

        fun HelperPlan.withLimit() = copy(planSettings = StoreFixtures.settings().copy(lateMarkingDays = 7))
        assertEquals(true, daysAgo(7).withLimit().canUnmark())
        assertEquals(false, daysAgo(8).withLimit().canUnmark())
        assertEquals(true, daysAgo(8).canUnmark(), "only the server knows")
    }
}
