package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.client.views.FormScope
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-10 Make smaller (spec 004 AC-18: "Make smaller opens the edit form with lower energy and the title ready
 * to rename"; Tasks "Automatic re-planning": "Make it smaller lowers the energy and lets the user rename it")
 * on the edit sheet's state holder. Today is Tuesday 15 December 2026, 15:00. The plan: laundry
 * ("Vasketøj", one-off, 2 energy points), a daily walk ("Gåtur", 2 points) and tidying ("Rydde op",
 * one-off, already 1 point).
 *
 * API (names chosen here), package `app.stow.ui.task`, on top of [TaskFormFlowAddTest]'s:
 * - `fun TaskFormFlow.openSmaller(occurrenceId: String)`: opens Edit on [occurrenceId] as `openEdit` does,
 *   with the form's energy one point lower.
 * - `TaskFormState.focusTitle: Boolean = false`: true when the title field should have the focus (the
 *   keyboard ready to rename), see [TaskFormSmallerScreenTest].
 *
 * Readings chosen: "lower energy" is one point lower, never below the lightest (1 stays 1); a repeating task
 * first asks "Only this time" or "This and all later times" as Edit does, and the form then opens lowered;
 * nothing is sent until the user saves (the form is the normal edit form).
 */
class TaskFormFlowSmallerTest {
    private val now: Now = at(15, 0)

    private val laundry = openTask("laundry", "Vasketøj")
    private val walk = openTask("walk", "Gåtur", repeat = RepeatRuleDto.Daily)
    private val tidy = openTask("tidy", "Rydde op").copy(energy = 1)

    private lateinit var queue: FakeQueue

    private fun flow(): TaskFormFlow {
        val tasks = listOf(laundry, walk, tidy)
        queue = FakeQueue(copyWith(tasks, tasks.map { occurrenceOf(it) })) { now }
        return TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-1" }
    }

    private fun TaskFormFlow.form() = assertNotNull(state.value.form)

    @Test
    fun `AC-18 Make smaller opens the edit form with one energy point less`() {
        val flow = flow()

        flow.openSmaller("occ-laundry")

        assertEquals(FormScope.SERIES, flow.form().scope)
        assertEquals("task-laundry", flow.form().taskId)
        assertEquals(1, flow.form().energy)
    }

    @Test
    fun `AC-18 Make smaller opens with the title ready to rename`() {
        val flow = flow()

        flow.openSmaller("occ-laundry")

        assertEquals("Vasketøj", flow.form().title)
        assertTrue(flow.state.value.focusTitle)
    }

    @Test
    fun `AC-18 a plain Edit does not put the focus on the title`() {
        val flow = flow()

        flow.openEdit("occ-laundry")

        assertFalse(flow.state.value.focusTitle)
        assertEquals(2, flow.form().energy)
    }

    @Test
    fun `AC-18 Make smaller never lowers the energy below the lightest`() {
        val flow = flow()

        flow.openSmaller("occ-tidy")

        assertEquals(1, flow.form().energy)
    }

    @Test
    fun `AC-18 Make smaller on a repeating task asks the scope as Edit does`() {
        val flow = flow()

        flow.openSmaller("occ-walk")

        assertEquals("occ-walk", flow.state.value.askScopeFor)
        assertNull(flow.state.value.form)
    }

    @Test
    fun `AC-18 Make smaller on a repeating task opens lowered after the scope is chosen`() {
        listOf(FormScope.SERIES, FormScope.ONCE).forEach { scope ->
            val flow = flow()
            flow.openSmaller("occ-walk")

            flow.chooseScope(scope)

            assertEquals(1, flow.form().energy, "energy after $scope")
            assertTrue(flow.state.value.focusTitle, "title focus after $scope")
        }
    }

    @Test
    fun `AC-18 Make smaller sends nothing until saved`() {
        val flow = flow()

        flow.openSmaller("occ-laundry")
        flow.close()

        assertTrue(queue.enqueued.isEmpty())
    }

    @Test
    fun `AC-18 saving the smaller form sends the lower energy and the new title`() =
        runBlocking {
            val flow = flow()
            flow.openSmaller("occ-laundry")
            flow.title("Vaske en maskine")

            flow.save()

            val edit = queue.enqueued.filterIsInstance<Action.EditTask>().single()
            assertEquals("task-laundry", edit.task.id)
            assertEquals("Vaske en maskine", edit.task.title)
            assertEquals(1, edit.task.energy)
        }
}
