package app.stow.client.views

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.FormHelper.ALERTED
import app.stow.client.views.FormHelper.NONE
import app.stow.client.views.FormHelper.NO_ALERTS
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.domain.IfNotDone
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-25 (AC-42, with AC-19): the two helper fields of the task form, "Alert helper if late" and "Tell the
 * helper" under If not done. The screen is tested in `shared/ui` `TaskFormHelperFieldsScreenTest`.
 *
 * API, chosen here:
 * - [TaskForm] gains, last and with defaults, `alertHelperAfterMinutes: Int? = null` (null is off) and `ifNotDone:
 *   IfNotDone = IfNotDone.NOTHING`. [TaskForms] fills both from the task.
 * - `enum class FormHelper { NONE, NO_ALERTS, ALERTED }`: no helper, one without the permission "Get alerts", and one
 *   with it.
 * - `fun TaskForm.helperFields(helper: FormHelper): HelperFields`, what the form shows of them, with `data class
 *   HelperFields(val alertWaits: List<Int>, val ifNotDone: List<IfNotDone>, val privateNote: Boolean, val suggested:
 *   Boolean, val noAlertsNote: Boolean = false)`. `alertWaits` are the waits in minutes to choose from beside off,
 *   shortest first; `ifNotDone` the choices of If not done in the order of the enum. An empty list means that the field
 *   does not show. `privateNote` is the line that the helper is told nothing of a private task; `suggested` that the
 *   alert is suggested; `noAlertsNote` is the line that the helper may not get alerts now.
 *
 * Readings:
 * - The spec names no waits but the 2 hours of its example: 15, 30, 60 and 120 minutes. Another stored wait is one of
 *   the choices too.
 * - "For fixed-time tasks" goes by the time mode, as the reminder does, also before a time is picked. The wait is kept
 *   in the open form when the time goes, and dropped when a task open for the day is saved, as the time itself is.
 * - If not done shows for appointments, as they are the only tasks Stow asks about afterwards, and for any task where
 *   it is something else than Nothing. Without a helper it has the two other choices.
 * - Another type brings its own If not done, unless something else than the old type's was chosen: that stays. The
 *   alert stays whatever the type, as no type has one of its own.
 * - A private task counts as one without a helper: what is set shows and is saved, nothing new is offered, and the
 *   line says why, where the helper could else have been told.
 * - A helper who may not get alerts changes none of the choices, also not the suggestion: the line says it, where the
 *   alert or "Tell the helper" can be chosen. The private line goes before it, so there is never more than one.
 * - "Only this time" has none of it, as it cannot change them.
 * - "The title is medicine" when a word in it is or ends with "medicin" or "medicinen". The suggestion never turns the
 *   alert on. It holds also when the alert is on, so that the field stays in its place when it is chosen.
 */
class TaskFormHelperFieldsTest {
    private val waits = listOf(15, 30, 60, 120)
    private val withoutTell = listOf(IfNotDone.NOTHING, IfNotDone.SUGGEST_FOLLOW_UP)
    private val nothing = HelperFields(emptyList(), emptyList(), privateNote = false, suggested = false)

    private val dentist = fixedTask("dentist", LocalTime(10, 0), title = "Tandlæge", anchored = true)
    private val both = dentist.copy(alertHelperAfterMinutes = 60, ifNotDone = IfNotDone.TELL_HELPER)

    private val newForm = TaskForms.add(shownToday(), afternoon, "task-new").copy(title = "Vasketøj")
    private val appointment = newForm.copy(title = "Tandlæge").withType(TaskType.APPOINTMENT)
    private val care = newForm.copy(title = "Tandbørstning").withType(TaskType.DAILY_CARE)

    private fun series(task: TaskDto): Pair<ShownPlan, TaskForm> {
        val plan = shownToday(task)
        return plan to assertIs<TaskForm>(TaskForms.editSeries(plan, occurrenceId(task), afternoon))
    }

    private fun once(task: TaskDto): Pair<ShownPlan, TaskForm> {
        val plan = shownToday(task)
        return plan to assertIs<TaskForm>(TaskForms.editOnce(plan, occurrenceId(task), afternoon))
    }

    private fun TaskForm.sent(plan: ShownPlan = shownToday()) = assertIs<FormSave.Send>(save(plan, afternoon)).actions

    private fun TaskForm.added() = assertIs<Action.AddTask>(sent().single()).task

    // ---- When they show ------------------------------------------------------------

    @Test
    fun `AC-42 the alert shows for a task with a fixed time while the user has a helper`() {
        assertEquals(waits, care.helperFields(ALERTED).alertWaits)
        assertEquals(emptyList(), care.helperFields(NONE).alertWaits)
        assertEquals(nothing, newForm.helperFields(ALERTED), "open for the day")
    }

    @Test
    fun `AC-42 Tell the helper is among the choices for an appointment while the user has a helper`() {
        assertEquals(IfNotDone.entries, appointment.helperFields(ALERTED).ifNotDone)
        assertEquals(withoutTell, appointment.helperFields(NONE).ifNotDone)
        assertEquals(emptyList(), care.helperFields(ALERTED).ifNotDone, "Stow never asks about it")
    }

    @Test
    fun `AC-42 what is already set shows without a helper and can be changed`() {
        val (plan, form) = series(both)
        assertEquals(HelperFields(waits, IfNotDone.entries, false, false), form.helperFields(NONE))

        val off = form.copy(alertHelperAfterMinutes = null, ifNotDone = IfNotDone.NOTHING)
        assertEquals(listOf<Action>(Action.EditTask("", dentist)), off.sent(plan))
    }

    @Test
    fun `AC-42 another wait that is already set is one of the choices`() {
        val form = care.copy(alertHelperAfterMinutes = 90)

        assertEquals(listOf(15, 30, 60, 90, 120), form.helperFields(ALERTED).alertWaits)
        assertEquals(listOf(15, 30, 60, 90, 120), form.helperFields(NONE).alertWaits)
    }

    @Test
    fun `AC-42 Only this time shows neither field`() {
        val (_, form) = once(both.copy(title = "Medicin", private = true, repeat = RepeatRuleDto.Daily))

        assertEquals(nothing, form.helperFields(ALERTED))
    }

    // ---- Private ---------------------------------------------------------------------

    @Test
    fun `AC-19 AC-42 a private task offers nothing about the helper and says why`() {
        val private = appointment.copy(private = true)

        assertEquals(HelperFields(emptyList(), withoutTell, true, false), private.helperFields(ALERTED))
        assertFalse(private.helperFields(NONE).privateNote, "there is nobody to tell")
        assertEquals(nothing, newForm.copy(private = true).helperFields(ALERTED), "nor for this task")
    }

    @Test
    fun `AC-19 AC-42 what is set on a private task still shows and is saved`() {
        val (plan, form) = series(both)
        val private = form.copy(private = true)

        assertEquals(HelperFields(waits, IfNotDone.entries, true, false), private.helperFields(ALERTED))
        assertEquals(listOf<Action>(Action.EditTask("", both.copy(private = true))), private.sent(plan))
    }

    // ---- A helper who may not get alerts -----------------------------------------------

    @Test
    fun `AC-42 with a helper who may not get alerts the fields are the same and a line says so`() {
        val medicine = care.copy(title = "Medicin")
        val openAppointment = appointment.copy(timeMode = TimeMode.OPEN_FOR_DAY)
        listOf(care, medicine, appointment, openAppointment, series(both).second).forEach { form ->
            val asEver = form.helperFields(ALERTED)
            assertFalse(asEver.noAlertsNote, form.title)
            assertEquals(asEver.copy(noAlertsNote = true), form.helperFields(NO_ALERTS), form.title)
        }
    }

    @Test
    fun `AC-42 nothing is said about alerts where neither field shows or without a helper`() {
        assertEquals(nothing, newForm.helperFields(NO_ALERTS), "open for the day")
        val (_, onlyOnce) = once(both.copy(repeat = RepeatRuleDto.Daily))
        assertEquals(nothing, onlyOnce.helperFields(NO_ALERTS), "only this time")
        assertFalse(series(both).second.helperFields(NONE).noAlertsNote, "already set, but no helper")
    }

    @Test
    fun `AC-19 AC-42 a private task has only the line about private`() {
        listOf(appointment, series(both).second).map { it.copy(private = true) }.forEach { form ->
            assertTrue(form.helperFields(NO_ALERTS).privateNote)
            assertEquals(form.helperFields(ALERTED), form.helperFields(NO_ALERTS))
        }
    }

    // ---- The type and the time ---------------------------------------------------------

    @Test
    fun `AC-42 a new task starts without an alert and with the If not done of its type`() {
        TaskType.entries.forEach { type ->
            val form = newForm.withType(type)
            val expected = if (type == TaskType.APPOINTMENT) IfNotDone.SUGGEST_FOLLOW_UP else IfNotDone.NOTHING
            assertEquals(null to expected, form.alertHelperAfterMinutes to form.ifNotDone, "$type")
        }
        assertEquals(IfNotDone.NOTHING, appointment.withType(TaskType.HOUSEHOLD).ifNotDone)
    }

    @Test
    fun `AC-42 another type keeps what was chosen`() {
        val chosen = appointment.copy(alertHelperAfterMinutes = 30, ifNotDone = IfNotDone.TELL_HELPER)

        val form = chosen.withType(TaskType.DAILY_CARE)

        assertEquals(30 to IfNotDone.TELL_HELPER, form.alertHelperAfterMinutes to form.ifNotDone)
        assertEquals(IfNotDone.entries, form.helperFields(ALERTED).ifNotDone, "so it can be seen")
    }

    @Test
    fun `AC-42 a task that is open for the day is saved without an alert`() {
        val (plan, form) = series(both)
        val open = form.copy(timeMode = TimeMode.OPEN_FOR_DAY, time = null)
        assertEquals(emptyList(), open.helperFields(ALERTED).alertWaits)

        val edited = assertIs<Action.EditTask>(open.sent(plan).single()).task
        assertNull(edited.alertHelperAfterMinutes)
        assertEquals(IfNotDone.TELL_HELPER, edited.ifNotDone)
        assertNull(newForm.copy(alertHelperAfterMinutes = 30).added().alertHelperAfterMinutes)
    }

    // ---- Saving --------------------------------------------------------------------------

    @Test
    fun `AC-42 a new task is added with both`() {
        val form = appointment.copy(time = LocalTime(10, 0), alertHelperAfterMinutes = 120)

        val task = form.copy(ifNotDone = IfNotDone.TELL_HELPER).added()

        assertEquals(120 to IfNotDone.TELL_HELPER, task.alertHelperAfterMinutes to task.ifNotDone)
        assertEquals(IfNotDone.NOTHING, form.copy(ifNotDone = IfNotDone.NOTHING).added().ifNotDone)
    }

    @Test
    fun `AC-42 all later times are saved with both and unchanged ones send nothing`() {
        val (plan, form) = series(dentist)
        val changed = form.copy(alertHelperAfterMinutes = 60, ifNotDone = IfNotDone.TELL_HELPER)
        assertEquals(listOf<Action>(Action.EditTask("", both)), changed.sent(plan))

        val (planWithBoth, same) = series(both)
        assertEquals(emptyList(), same.sent(planWithBoth))
    }

    @Test
    fun `AC-42 Only this time never changes them`() {
        val task = both.copy(anchored = false, repeat = RepeatRuleDto.Daily)
        val (plan, form) = once(task)
        val changed = form.copy(title = "Tandlægen", alertHelperAfterMinutes = null, ifNotDone = IfNotDone.NOTHING)

        val expected = Action.EditOccurrence("", task.id, TODAY, title = "Tandlægen")
        assertEquals(listOf<Action>(expected), changed.sent(plan))
    }

    // ---- Medicine ------------------------------------------------------------------------

    @Test
    fun `AC-42 the alert is suggested when the title is medicine and stays off until it is chosen`() {
        fun suggested(title: String) = care.copy(title = title).helperFields(ALERTED).suggested

        listOf("Medicin", " medicin ", "Tag medicin kl. 8", "MEDICINEN", "Morgenmedicin").forEach {
            assertTrue(suggested(it), it)
        }
        listOf("", "Tandbørstning", "Medicinsk afdeling").forEach { assertFalse(suggested(it), it) }
        val medicine = care.copy(title = "Medicin", time = LocalTime(8, 0))
        assertNull(medicine.added().alertHelperAfterMinutes)
        val chosen = medicine.copy(alertHelperAfterMinutes = 120)
        assertTrue(chosen.helperFields(ALERTED).suggested, "the field stays where it is")
    }

    @Test
    fun `AC-42 the alert is not suggested where it could not be given`() {
        val medicine = care.copy(title = "Medicin")

        assertFalse(medicine.helperFields(NONE).suggested, "no helper")
        assertFalse(medicine.copy(private = true).helperFields(ALERTED).suggested, "private")
        val open = medicine.copy(timeMode = TimeMode.OPEN_FOR_DAY)
        assertFalse(open.helperFields(ALERTED).suggested, "open for the day")
    }
}
