package app.stow.client.views

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.WeekFixtures.plan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * T-38 (spec 003 AC-52 "The pictogram belongs to the task"): until the
 * picker (T-39) exists, every action the task sheet makes from a task keeps
 * the pictogram the task has, so editing other fields never drops it.
 *
 * API used: `TaskForms.editSeries`, `TaskForms.anchorToggle`,
 * `TaskForms.privateToggle` (T-14); `TaskDto.pictogram` (T-38).
 *
 * T-39 (AC-52 "Picking one sets the task's pictogram, and Fjern billede
 * clears it"): the form carries the pictogram, so the picker in the add and
 * edit sheet sets it through the form and a save sends it with the task.
 * API assumed (T-39): `TaskForm.pictogram: String? = null`, the last
 * property of [TaskForm]; `TaskForms.add` leaves it null and
 * `TaskForms.editSeries` fills it from the task.
 *
 * Scenario: [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00.
 */
class TaskFormPictogramTest {
    private val teeth =
        openTask("teeth", title = "Børste tænder").copy(repeat = RepeatRuleDto.Daily, pictogram = "brush_teeth")

    private val shown = plan(listOf(teeth), listOf(occurrenceOf(teeth)))

    @Test
    fun `AC-52 This and all later times keeps the pictogram of the task`() {
        val form = assertIs<TaskForm>(TaskForms.editSeries(shown, occurrenceId(teeth), afternoon))

        val actions = assertIs<FormSave.Send>(form.copy(title = "Tandbørstning").save(shown, afternoon)).actions

        assertEquals(listOf<Action>(Action.EditTask("", teeth.copy(title = "Tandbørstning"))), actions)
    }

    @Test
    fun `AC-52 Anchor keeps the pictogram of the task`() {
        val action = assertIs<Action.EditTask>(TaskForms.anchorToggle(shown, teeth.id))

        assertEquals("brush_teeth", action.task.pictogram)
    }

    @Test
    fun `AC-52 Make private keeps the pictogram of the task`() {
        val action = assertIs<Action.EditTask>(TaskForms.privateToggle(shown, teeth.id))

        assertEquals("brush_teeth", action.task.pictogram)
    }

    @Test
    fun `AC-52 a new task starts without a pictogram`() {
        assertNull(TaskForms.add(shown, afternoon, "task-new").pictogram)
    }

    @Test
    fun `AC-52 a picked pictogram is saved with the new task`() {
        val form = TaskForms.add(shown, afternoon, "task-new").copy(title = "Tandlæge", pictogram = "dentist")

        val added = assertIs<Action.AddTask>(assertIs<FormSave.Send>(form.save(shown, afternoon)).actions.single())

        assertEquals("dentist", added.task.pictogram)
    }

    @Test
    fun `AC-52 the edit form shows the pictogram of the task`() {
        val form = assertIs<TaskForm>(TaskForms.editSeries(shown, occurrenceId(teeth), afternoon))

        assertEquals("brush_teeth", form.pictogram)
    }

    @Test
    fun `AC-52 picking another pictogram changes it for the whole task`() {
        val form = assertIs<TaskForm>(TaskForms.editSeries(shown, occurrenceId(teeth), afternoon))

        val actions = assertIs<FormSave.Send>(form.copy(pictogram = "toothbrush").save(shown, afternoon)).actions

        assertEquals(listOf<Action>(Action.EditTask("", teeth.copy(pictogram = "toothbrush"))), actions)
    }

    @Test
    fun `AC-52 Fjern billede saves the task without a pictogram`() {
        val form = assertIs<TaskForm>(TaskForms.editSeries(shown, occurrenceId(teeth), afternoon))

        val actions = assertIs<FormSave.Send>(form.copy(pictogram = null).save(shown, afternoon)).actions

        assertEquals(listOf<Action>(Action.EditTask("", teeth.copy(pictogram = null))), actions)
    }
}
