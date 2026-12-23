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
import app.stow.client.views.WeekFixtures.plan
import app.stow.domain.RemindBefore
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * T-11 the reminder fields of the add and edit sheet, the saving rules in
 * `shared/client` (spec 004 AC-2 with AC-1's fields; Views "Reminders" table,
 * "Adding a task"). The UI part is in `shared/ui` `TaskFormReminder*Test`.
 *
 * API assumed (T-11), in [TaskForm], after the existing properties and with
 * defaults so existing callers still compile:
 * - `remindBefore: RemindBefore = RemindBefore.AT_TIME` ("Påmindelse" for a
 *   task with a fixed time: at the time, 5, 15, 30 or 60 minutes before);
 * - `ownReminder: LocalTime? = null` (the own reminder of a task open for the
 *   day; null is none).
 * [TaskForms.add] starts with AT_TIME and no own reminder; [TaskForms.editSeries]
 * fills both from the task; [TaskForms.editOnce] fills the own reminder with
 * the one this time has (its change, else the series').
 *
 * Saving, per scope (readings chosen from AC-1 and AC-2, which name no limits):
 * - ADD (`AddTask`) and SERIES (`EditTask`) save both fields. The own reminder
 *   is only saved while the form is open for the day: with a fixed time it is
 *   dropped (the domain refuses an own reminder on a fixed-time task), as the
 *   series save already drops a time on a task open for the day. No new
 *   `FormProblem`: any clock time is allowed (waking hours are applied when
 *   the notifications are planned, AC-5).
 * - ONCE (`EditOccurrence`) carries the own reminder for this time
 *   ("'Only this time' can change the own reminder time for that time").
 *   Like the other fields of AC-48, a value equal to the series' is sent as
 *   null ("same as the series"), and each `EditOccurrence` repeats every
 *   change this time still has, so a stored own-reminder change is never
 *   dropped by editing another field (the server replaces the changes
 *   wholesale). "Remind before" has no place in `EditOccurrence`, so it is not
 *   sent for "Only this time" (as priority is not).
 *
 * Scenario: [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00. A
 * daily walk open for the day ("Gåtur", own reminder 08:00) and daily
 * vitamins at 08:00 ("Vitaminer", remind 15 minutes before).
 */
class TaskFormReminderTest {
    private val eight = LocalTime(8, 0)
    private val nine = LocalTime(9, 0)
    private val halfPastNine = LocalTime(9, 30)

    private val walk = openTask("walk", title = "Gåtur").copy(repeat = RepeatRuleDto.Daily, ownReminder = eight)
    private val pill =
        fixedTask("pill", eight, title = "Vitaminer").copy(
            repeat = RepeatRuleDto.Daily,
            remindBefore = RemindBefore.MIN_15,
        )

    private val newForm: TaskForm = TaskForms.add(plan(emptyList()), afternoon, "task-new")

    private fun planWith(
        task: TaskDto,
        occurrence: OccurrenceDto = occurrenceOf(task),
    ): ShownPlan = plan(listOf(task), listOf(occurrence))

    private fun series(task: TaskDto): Pair<ShownPlan, TaskForm> {
        val shown = planWith(task)
        return shown to assertIs<TaskForm>(TaskForms.editSeries(shown, occurrenceId(task), afternoon))
    }

    private fun once(
        task: TaskDto,
        overrides: OccurrenceOverridesDto? = null,
    ): Pair<ShownPlan, TaskForm> {
        val shown = planWith(task, occurrenceOf(task, overrides = overrides))
        return shown to assertIs<TaskForm>(TaskForms.editOnce(shown, occurrenceId(task), afternoon))
    }

    private fun sent(save: FormSave): List<Action> = assertIs<FormSave.Send>(save).actions

    private fun added(form: TaskForm): TaskDto {
        val actions = sent(form.save(plan(emptyList()), afternoon))
        return assertIs<Action.AddTask>(actions.single()).task
    }

    // ---- Add -----------------------------------------------------------------

    @Test
    fun `AC-2 a new form reminds at the time and has no own reminder`() {
        assertEquals(RemindBefore.AT_TIME, newForm.remindBefore)
        assertNull(newForm.ownReminder)
    }

    @Test
    fun `AC-2 a new task open for the day saves its own reminder with AddTask`() {
        val task = added(newForm.copy(title = "Ring til Mor", ownReminder = halfPastNine))

        assertEquals(TimeMode.OPEN_FOR_DAY, task.timeMode)
        assertEquals(halfPastNine, task.ownReminder)
    }

    @Test
    fun `AC-2 a new task without changes saves remind at the time and no own reminder`() {
        val task = added(newForm.copy(title = "Ring til Mor"))

        assertEquals(RemindBefore.AT_TIME, task.remindBefore)
        assertNull(task.ownReminder)
    }

    @Test
    fun `AC-2 a new task with a time saves its Remind choice with AddTask`() {
        val form =
            newForm.copy(
                title = "Tandlæge",
                timeMode = TimeMode.FIXED_TIME,
                time = LocalTime(10, 0),
                remindBefore = RemindBefore.MIN_30,
            )

        assertEquals(RemindBefore.MIN_30, added(form).remindBefore)
    }

    @Test
    fun `AC-2 a new task with a time saves no own reminder`() {
        val form =
            newForm.copy(
                title = "Tandlæge",
                timeMode = TimeMode.FIXED_TIME,
                time = LocalTime(10, 0),
                ownReminder = halfPastNine,
            )

        val task = added(form)

        assertEquals(LocalTime(10, 0), task.time)
        assertNull(task.ownReminder)
    }

    // ---- This and all later times ---------------------------------------------

    @Test
    fun `AC-2 the series form shows the own reminder of the task`() {
        val (_, form) = series(walk)

        assertEquals(eight, form.ownReminder)
    }

    @Test
    fun `AC-2 the series form shows the Remind choice of the task`() {
        val (_, form) = series(pill)

        assertEquals(RemindBefore.MIN_15, form.remindBefore)
    }

    @Test
    fun `AC-2 all later times saves a changed own reminder with EditTask`() {
        val (shown, form) = series(walk)

        val actions = sent(form.copy(ownReminder = nine).save(shown, afternoon))

        assertEquals(listOf<Action>(Action.EditTask("", walk.copy(ownReminder = nine))), actions)
    }

    @Test
    fun `AC-2 all later times saves a removed own reminder with EditTask`() {
        val (shown, form) = series(walk)

        val actions = sent(form.copy(ownReminder = null).save(shown, afternoon))

        assertEquals(listOf<Action>(Action.EditTask("", walk.copy(ownReminder = null))), actions)
    }

    @Test
    fun `AC-2 all later times saves a changed Remind choice with EditTask`() {
        val (shown, form) = series(pill)

        val actions = sent(form.copy(remindBefore = RemindBefore.MIN_60).save(shown, afternoon))

        assertEquals(listOf<Action>(Action.EditTask("", pill.copy(remindBefore = RemindBefore.MIN_60))), actions)
    }

    @Test
    fun `AC-2 all later times keeps both reminder fields when another field changes`() {
        val (shown, form) = series(pill)

        val actions = sent(form.copy(title = "Vitaminer og fiskeolie").save(shown, afternoon))

        val edited = assertIs<Action.EditTask>(actions.single()).task
        assertEquals(RemindBefore.MIN_15, edited.remindBefore)
        assertEquals(pill.copy(title = "Vitaminer og fiskeolie"), edited)
    }

    @Test
    fun `AC-2 all later times with a new fixed time drops the own reminder`() {
        val (shown, form) = series(walk)
        val fixed = form.copy(timeMode = TimeMode.FIXED_TIME, time = LocalTime(16, 0))

        val edited = assertIs<Action.EditTask>(sent(fixed.save(shown, afternoon)).single()).task

        assertEquals(LocalTime(16, 0), edited.time)
        assertNull(edited.ownReminder)
    }

    @Test
    fun `AC-2 saving the series form with its reminders unchanged sends nothing`() {
        val (shown, form) = series(walk)

        assertEquals(emptyList(), sent(form.save(shown, afternoon)))
    }

    // ---- Only this time ---------------------------------------------------------

    @Test
    fun `AC-2 Only this time shows the own reminder of the series when this time has no change`() {
        val (_, form) = once(walk)

        assertEquals(FormScope.ONCE, form.scope)
        assertEquals(eight, form.ownReminder)
    }

    @Test
    fun `AC-2 Only this time shows the own reminder changed for this time`() {
        val (_, form) = once(walk, OccurrenceOverridesDto(ownReminder = halfPastNine))

        assertEquals(halfPastNine, form.ownReminder)
    }

    @Test
    fun `AC-2 Only this time sends a changed own reminder with EditOccurrence`() {
        val (shown, form) = once(walk)

        val actions = sent(form.copy(ownReminder = halfPastNine).save(shown, afternoon))

        val expected = Action.EditOccurrence("", walk.id, TODAY, ownReminder = halfPastNine)
        assertEquals(listOf<Action>(expected), actions)
    }

    @Test
    fun `AC-2 Only this time can give one time an own reminder the series does not have`() {
        val plain = walk.copy(ownReminder = null)
        val (shown, form) = once(plain)

        val actions = sent(form.copy(ownReminder = nine).save(shown, afternoon))

        assertEquals(listOf<Action>(Action.EditOccurrence("", plain.id, TODAY, ownReminder = nine)), actions)
    }

    @Test
    fun `AC-2 Only this time keeps a stored own reminder change when the title changes`() {
        val (shown, form) = once(walk, OccurrenceOverridesDto(ownReminder = halfPastNine))

        val actions = sent(form.copy(title = "Kort gåtur").save(shown, afternoon))

        val expected = Action.EditOccurrence("", walk.id, TODAY, title = "Kort gåtur", ownReminder = halfPastNine)
        assertEquals(listOf<Action>(expected), actions)
    }

    @Test
    fun `AC-2 Only this time saved unchanged with a stored own reminder change sends nothing`() {
        val (shown, form) = once(walk, OccurrenceOverridesDto(ownReminder = halfPastNine))

        assertEquals(emptyList(), sent(form.save(shown, afternoon)))
    }

    @Test
    fun `AC-2 Only this time with the own reminder set back to the series makes it the same as the series`() {
        val (shown, form) = once(walk, OccurrenceOverridesDto(title = "Kort gåtur", ownReminder = halfPastNine))

        val actions = sent(form.copy(ownReminder = eight).save(shown, afternoon))

        val expected = Action.EditOccurrence("", walk.id, TODAY, title = "Kort gåtur", ownReminder = null)
        assertEquals(listOf<Action>(expected), actions)
    }

    @Test
    fun `AC-2 Only this time does not change the series own reminder`() {
        val (shown, form) = once(walk)

        val actions = sent(form.copy(ownReminder = halfPastNine).save(shown, afternoon))

        assertEquals(emptyList(), actions.filterIsInstance<Action.EditTask>())
    }

    @Test
    fun `AC-2 Only this time does not send a changed Remind choice`() {
        val (shown, form) = once(pill)

        assertEquals(emptyList(), sent(form.copy(remindBefore = RemindBefore.MIN_60).save(shown, afternoon)))
    }

    @Test
    fun `AC-2 Only this time on a task with a time sends no own reminder`() {
        val (shown, form) = once(pill)

        val actions = sent(form.copy(title = "Fiskeolie", ownReminder = halfPastNine).save(shown, afternoon))

        assertEquals(listOf<Action>(Action.EditOccurrence("", pill.id, TODAY, title = "Fiskeolie")), actions)
    }
}
