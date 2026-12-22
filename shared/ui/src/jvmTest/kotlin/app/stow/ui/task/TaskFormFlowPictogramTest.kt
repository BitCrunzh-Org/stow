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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-39 the add and edit sheet with the pictogram picker (spec 003 AC-52 "Picking one sets the task's pictogram,
 * and Fjern billede clears it. The pictogram belongs to the task"). The picker reports a pick or a clear as the
 * whole form with `pictogram` changed, through `change` like every field under More (see
 * [PictogramPickerScreenTest]); a save sends it. On the JVM over [FakeQueue]; today is Tuesday 15 December 2026,
 * 15:00.
 *
 * API assumed (T-39): `TaskForm.pictogram: String? = null` in `shared/client` (see `TaskFormPictogramTest`).
 */
class TaskFormFlowPictogramTest {
    private val now: Now = at(15, 0)

    private val teeth =
        openTask("teeth", "Børste tænder", repeat = RepeatRuleDto.Daily).copy(pictogram = "brush_teeth")

    private lateinit var queue: FakeQueue

    private fun flow(): TaskFormFlow {
        queue = FakeQueue(copyWith(listOf(teeth), listOf(occurrenceOf(teeth)))) { now }
        return TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-1" }
    }

    private fun TaskFormFlow.form() = assertNotNull(state.value.form)

    /** The flow with "This and all later times" of the teeth open. */
    private fun editingTeeth(): TaskFormFlow {
        val flow = flow()
        flow.openEdit("occ-teeth")
        flow.chooseScope(FormScope.SERIES)
        return flow
    }

    @Test
    fun `AC-52 a picked pictogram shows in the open form`() {
        val flow = flow()
        flow.openAdd()

        flow.change(flow.form().copy(pictogram = "dentist"))

        assertEquals("dentist", flow.form().pictogram)
    }

    @Test
    fun `AC-52 the new task is added with the picked pictogram`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Tandlæge")
            flow.change(flow.form().copy(pictogram = "dentist"))

            flow.save()

            assertEquals("dentist", assertIs<Action.AddTask>(queue.enqueued.single()).task.pictogram)
        }

    @Test
    fun `AC-52 editing a task opens with its pictogram`() {
        assertEquals("brush_teeth", editingTeeth().form().pictogram)
    }

    @Test
    fun `AC-52 another pictogram is saved for all times of the task`() =
        runBlocking {
            val flow = editingTeeth()
            flow.change(flow.form().copy(pictogram = "toothbrush"))

            flow.save()

            val edited = teeth.copy(pictogram = "toothbrush")
            assertEquals(listOf<Action>(Action.EditTask("action-1", edited)), queue.enqueued)
        }

    @Test
    fun `AC-52 Fjern billede saves the task without its pictogram`() =
        runBlocking {
            val flow = editingTeeth()
            flow.change(flow.form().copy(pictogram = null))

            flow.save()

            assertEquals(listOf<Action>(Action.EditTask("action-1", teeth.copy(pictogram = null))), queue.enqueued)
            assertNull(flow.state.value.form)
        }
}
