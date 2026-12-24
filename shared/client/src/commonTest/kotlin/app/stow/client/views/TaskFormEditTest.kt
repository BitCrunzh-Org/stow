package app.stow.client.views

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.WeekFixtures.FRIDAY
import app.stow.client.views.WeekFixtures.THURSDAY
import app.stow.client.views.WeekFixtures.plan
import app.stow.domain.IfNotDone
import app.stow.domain.Priority
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * T-14 task form logic, editing a task and the task sheet toggles (spec 003
 * AC-37, AC-48 client part; plan 003 "views/TaskForm.kt"; Views "Actions on
 * a task"; Tasks "Task status and repetition" rule 5). The form type is
 * described in [TaskFormAddTest]; the edit entry points named here are:
 * - `TaskForms.editAsks(plan, occurrenceId): Boolean`: true when Edit first
 *   asks "Only this time" or "This and all later times" (a repeating task).
 * - `TaskForms.editSeries(plan, occurrenceId, now): TaskForm?`: the series
 *   fields (scope SERIES); saving sends `EditTask` with the task's other
 *   fields, also the helper fields, unchanged.
 * - `TaskForms.editOnce(plan, occurrenceId, now): TaskForm?`: the values this
 *   time shows (its overrides, else the series), its day and time (scope
 *   ONCE). Saving sends `EditOccurrence` when the overrides change, then
 *   `MoveByHand` when the day or time changes; an Anchored task first asks
 *   to unanchor (as dragging does, AC-31).
 * - `TaskForms.anchorToggle(plan, taskId): Action?` and
 *   `TaskForms.privateToggle(plan, taskId): Action?`; null for a task not in
 *   the plan.
 *
 * Decisions (AC-48 and the `EditOccurrence` docs): each `EditOccurrence`
 * states the whole set of changes for that time, so a value still different
 * from the series is sent again; a value set back to the series value, and
 * an emptied note, is sent as null ("same as the series"). So a one-time
 * note cannot be made empty while the series has one: that time shows the
 * series note again. An empty title is refused rather than read as "same as
 * the series". Fields `EditOccurrence` has no place for (such as priority)
 * are not sent for "Only this time".
 *
 * Scenario: [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00.
 */
class TaskFormEditTest {
    private val walk = openTask("walk", title = "Gåtur").copy(repeat = RepeatRuleDto.Daily, note = "Rundt om søen")
    private val pill = fixedTask("pill", LocalTime(8, 0), title = "Vitaminer").copy(repeat = RepeatRuleDto.Daily)
    private val medicine =
        fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true).copy(repeat = RepeatRuleDto.Daily)
    private val laundry = openTask("laundry", title = "Vasketøj")

    private fun planWith(
        task: TaskDto,
        occurrence: OccurrenceDto = occurrenceOf(task),
    ): ShownPlan = plan(listOf(task, walk, laundry).distinctBy { it.id }, listOf(occurrence))

    private fun once(
        task: TaskDto,
        overrides: OccurrenceOverridesDto? = null,
    ): Pair<ShownPlan, TaskForm> {
        val plan = planWith(task, occurrenceOf(task, overrides = overrides))
        return plan to assertIs<TaskForm>(TaskForms.editOnce(plan, occurrenceId(task), afternoon))
    }

    private fun sent(save: FormSave): List<Action> = assertIs<FormSave.Send>(save).actions

    private fun edit(
        task: TaskDto,
        title: String? = null,
        energy: Int? = null,
        durationMinutes: Int? = null,
        note: String? = null,
    ): Action.EditOccurrence = Action.EditOccurrence("", task.id, TODAY, title, energy, durationMinutes, note)

    @Test
    fun `AC-37 Edit asks Only this time or This and all later times for a repeating task only`() {
        val plan = plan(listOf(walk, laundry), listOf(occurrenceOf(walk), occurrenceOf(laundry)))

        assertEquals(true, TaskForms.editAsks(plan, occurrenceId(walk)))
        assertEquals(false, TaskForms.editAsks(plan, occurrenceId(laundry)))
    }

    @Test
    fun `AC-37 This and all later times shows the series values`() {
        val plan = planWith(walk, occurrenceOf(walk, overrides = OccurrenceOverridesDto(title = "Kort gåtur")))

        val form = assertIs<TaskForm>(TaskForms.editSeries(plan, occurrenceId(walk), afternoon))

        assertEquals(FormScope.SERIES, form.scope)
        assertEquals(walk.id, form.taskId)
        assertEquals("Gåtur", form.title)
        assertEquals(walk.date, form.day)
        assertEquals(walk.energy, form.energy)
        assertEquals("Rundt om søen", form.note)
    }

    @Test
    fun `AC-37 This and all later times sends EditTask`() {
        val plan = planWith(walk)
        val form = assertIs<TaskForm>(TaskForms.editSeries(plan, occurrenceId(walk), afternoon))

        val actions = sent(form.copy(title = "Lang gåtur").save(plan, afternoon))

        assertEquals(listOf(Action.EditTask("", walk.copy(title = "Lang gåtur"))), actions)
    }

    @Test
    fun `AC-37 editing a task that does not repeat sends EditTask and keeps the helper fields`() {
        val single = medicine.copy(repeat = RepeatRuleDto.None)
        val task = single.copy(alertHelperAfterMinutes = 15, ifNotDone = IfNotDone.TELL_HELPER)
        val plan = planWith(task)
        val form = assertIs<TaskForm>(TaskForms.editSeries(plan, occurrenceId(task), afternoon))

        val actions = sent(form.copy(priority = Priority.HIGH).save(plan, afternoon))

        assertEquals(listOf(Action.EditTask("", task.copy(priority = Priority.HIGH))), actions)
    }

    @Test
    fun `AC-37 saving the series form unchanged sends nothing`() {
        val plan = planWith(walk)
        val form = assertIs<TaskForm>(TaskForms.editSeries(plan, occurrenceId(walk), afternoon))

        assertEquals(emptyList(), sent(form.save(plan, afternoon)))
    }

    @Test
    fun `AC-37 the series form refuses a blank title`() {
        val plan = planWith(walk)
        val form = assertIs<TaskForm>(TaskForms.editSeries(plan, occurrenceId(walk), afternoon))

        val save = assertIs<FormSave.Invalid>(form.copy(title = " ").save(plan, afternoon))

        assertEquals(setOf(FormProblem.TITLE_MISSING), save.problems)
    }

    @Test
    fun `AC-48 Only this time shows the values changed for this time over the series`() {
        val (_, form) = once(walk, OccurrenceOverridesDto(title = "Kort gåtur", durationMinutes = 15))

        assertEquals(FormScope.ONCE, form.scope)
        assertEquals(walk.id, form.taskId)
        assertEquals(TODAY, form.repeatDate)
        assertEquals("Kort gåtur", form.title)
        assertEquals(15, form.durationMinutes)
        assertEquals(walk.energy, form.energy)
        assertEquals("Rundt om søen", form.note)
        assertEquals(TODAY, form.day)
        assertNull(form.time)
    }

    @Test
    fun `AC-48 Only this time sends EditOccurrence with just the changed field`() {
        val (plan, form) = once(walk)

        val actions = sent(form.copy(energy = 3).save(plan, afternoon))

        assertEquals(listOf(edit(walk, energy = 3)), actions)
    }

    @Test
    fun `AC-48 a new edit of this time repeats the changes it already had`() {
        val (plan, form) = once(walk, OccurrenceOverridesDto(title = "Kort gåtur", durationMinutes = 15))

        val actions = sent(form.copy(energy = 3).save(plan, afternoon))

        assertEquals(listOf(edit(walk, title = "Kort gåtur", energy = 3, durationMinutes = 15)), actions)
    }

    @Test
    fun `AC-48 setting a value back to the series value makes this time the same as the series`() {
        val (plan, form) = once(walk, OccurrenceOverridesDto(title = "Kort gåtur"))

        val action = assertIs<Action.EditOccurrence>(sent(form.copy(title = "Gåtur").save(plan, afternoon)).single())

        assertEquals(edit(walk), action)
        assertNull(action.overrides)
    }

    @Test
    fun `AC-48 an emptied note only this time goes back to the series note`() {
        val (plan, form) = once(walk, OccurrenceOverridesDto(note = "Kun til bænken i dag"))

        val actions = sent(form.copy(note = "").save(plan, afternoon))

        assertEquals(listOf(edit(walk)), actions)
    }

    @Test
    fun `AC-48 emptying the series note only this time sends nothing`() {
        val (plan, form) = once(walk)

        assertEquals(emptyList(), sent(form.copy(note = "").save(plan, afternoon)))
    }

    @Test
    fun `AC-48 saving Only this time unchanged sends nothing`() {
        val (plan, form) = once(walk, OccurrenceOverridesDto(title = "Kort gåtur"))

        assertEquals(emptyList(), sent(form.save(plan, afternoon)))
    }

    @Test
    fun `AC-48 Only this time does not send fields EditOccurrence has no place for`() {
        val (plan, form) = once(walk)

        assertEquals(emptyList(), sent(form.copy(priority = Priority.HIGH).save(plan, afternoon)))
    }

    @Test
    fun `AC-48 Only this time refuses a blank title`() {
        val (plan, form) = once(walk, OccurrenceOverridesDto(title = "Kort gåtur"))

        val save = assertIs<FormSave.Invalid>(form.copy(title = "").save(plan, afternoon))

        assertEquals(setOf(FormProblem.TITLE_MISSING), save.problems)
    }

    @Test
    fun `AC-37 a new day only this time sends MoveByHand for the moved time`() {
        val moved = occurrenceOf(walk).copy(date = THURSDAY)
        val plan = planWith(walk, moved)
        val form = assertIs<TaskForm>(TaskForms.editOnce(plan, moved.id, afternoon))

        assertEquals(THURSDAY, form.day)
        val actions = sent(form.copy(day = FRIDAY).save(plan, afternoon))

        assertEquals(listOf(Action.MoveByHand("", walk.id, TODAY, FRIDAY, null)), actions)
    }

    @Test
    fun `AC-37 a new time and title only this time sends EditOccurrence and then MoveByHand`() {
        val (plan, form) = once(pill)

        assertEquals(LocalTime(8, 0), form.time)
        val actions = sent(form.copy(title = "Vitaminer og fiskeolie", time = LocalTime(9, 0)).save(plan, afternoon))

        assertEquals(
            listOf(
                edit(pill, title = "Vitaminer og fiskeolie"),
                Action.MoveByHand("", pill.id, TODAY, TODAY, LocalTime(9, 0)),
            ),
            actions,
        )
    }

    @Test
    fun `AC-37 a new day for an Anchored task only this time asks to unanchor first`() {
        val (plan, form) = once(medicine)

        val changed = form.copy(title = "Medicin dobbelt", day = FRIDAY)

        val ask = assertIs<FormSave.AskUnanchor>(changed.save(plan, afternoon))

        val edit = edit(medicine, title = "Medicin dobbelt")
        val move = Action.MoveByHand("", medicine.id, TODAY, FRIDAY, LocalTime(20, 0))
        assertEquals(medicine.id, ask.taskId)
        assertEquals("Medicin", ask.title)
        assertEquals(listOf(edit, Action.Unanchor("", medicine.id), move), ask.answer(unanchor = true))
        assertEquals(listOf<Action>(edit), ask.answer(unanchor = false))
    }

    @Test
    fun `AC-48 a new title for an Anchored task only this time is sent without asking`() {
        val (plan, form) = once(medicine)

        val actions = sent(form.copy(title = "Medicin dobbelt").save(plan, afternoon))

        assertEquals(listOf(edit(medicine, title = "Medicin dobbelt")), actions)
    }

    @Test
    fun `AC-37 editing a time that is not in the plan opens no form`() {
        val plan = planWith(walk)

        assertNull(TaskForms.editOnce(plan, "occ-gone", afternoon))
        assertNull(TaskForms.editSeries(plan, "occ-gone", afternoon))
    }

    @Test
    fun `AC-37 Anchor sends EditTask with Anchored on`() {
        val plan = planWith(laundry)

        assertEquals(Action.EditTask("", laundry.copy(anchored = true)), TaskForms.anchorToggle(plan, laundry.id))
    }

    @Test
    fun `AC-37 Unanchor sends Unanchor`() {
        val plan = planWith(medicine)

        assertEquals(Action.Unanchor("", medicine.id), TaskForms.anchorToggle(plan, medicine.id))
    }

    @Test
    fun `AC-37 Make private and Make shared send EditTask`() {
        val shared = planWith(laundry)
        val hidden = laundry.copy(private = true)

        assertEquals(Action.EditTask("", hidden), TaskForms.privateToggle(shared, laundry.id))
        assertEquals(Action.EditTask("", laundry), TaskForms.privateToggle(planWith(hidden), laundry.id))
    }

    @Test
    fun `AC-37 the toggles do nothing for a task not in the plan`() {
        val plan = planWith(laundry)

        assertNull(TaskForms.anchorToggle(plan, "task-gone"))
        assertNull(TaskForms.privateToggle(plan, "task-gone"))
    }
}
