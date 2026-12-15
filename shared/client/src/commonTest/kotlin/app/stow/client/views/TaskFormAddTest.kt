package app.stow.client.views

import app.stow.api.Action
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.api.toDto
import app.stow.api.toUserSettings
import app.stow.client.store.StoreFixtures
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.WeekFixtures.FRIDAY
import app.stow.client.views.WeekFixtures.WEDNESDAY
import app.stow.client.views.WeekFixtures.day
import app.stow.client.views.WeekFixtures.daysAgo
import app.stow.client.views.WeekFixtures.plan
import app.stow.domain.CancelNearNextRepeat
import app.stow.domain.Energy
import app.stow.domain.IfNotDone
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.TypeDefaults
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * T-14 task form logic, adding a task (spec 003 AC-36; plan 003
 * "views/TaskForm.kt"; Views "Adding a task"; Tasks "Task fields", "Task
 * types"). Editing is in [TaskFormEditTest].
 *
 * Intended API (names chosen here), package `app.stow.client.views`:
 * - `data class TaskForm(scope: FormScope, taskId: String, repeatDate: LocalDate?,
 *   title: String, day: LocalDate?, type: TaskType, timeMode: TimeMode,
 *   time: LocalTime?, preferredTime: PreferredTime?, durationMinutes: Int,
 *   anchored: Boolean, priority: Priority, energy: Int, restAfterMinutes: Int,
 *   repeat: RepeatRuleDto, cancelNearNextRepeat: CancelNearNextRepeatDto,
 *   doneBy: LocalDate?, autoMoveOff: Boolean, private: Boolean, note: String)`.
 *   The sheet changes plain fields with `copy`; `preferredTime` null means
 *   "taken from the time" as in `Task.create`; `day` null means "Pick a day"
 *   was tapped and no day picked yet.
 *   - `withType(type)`: the type and its `TypeDefaults` (anchored, energy,
 *     time mode, repeats); the time is cleared when the time mode becomes open.
 *   - `withDayChip(chip: DayChip, now)`, `dayChip(now): DayChip`.
 *   - `problems(): Set<FormProblem>`, `save(plan, now): FormSave`.
 * - `enum class FormScope { ADD, SERIES, ONCE }`, `enum class DayChip { TODAY,
 *   TOMORROW, PICK }`, `enum class FormProblem { TITLE_MISSING,
 *   TITLE_TOO_LONG, DAY_MISSING, NOTE_TOO_LONG }`.
 * - `sealed class FormSave`: `Send(actions)`, `Invalid(problems)`,
 *   `AskUnanchor(taskId, title, …)` with `answer(unanchor): List<Action>`.
 * - `object TaskForms`: `add(plan, now, newTaskId)`, `recentTitles(plan, typed)`,
 *   and the edit entry points in [TaskFormEditTest].
 *
 * Actions carry `clientActionId = ""`; the queue gives the real id. The new
 * task's id is passed in, since view logic has no `Random`.
 *
 * Decisions: the title is saved without surrounding spaces and a blank note
 * as none; the limits are the server's `AddTask` ones (a title that is not
 * blank, title and note at most 65 535 UTF-8 bytes). Recent titles are
 * titles in the plan starting with the typed text (ignoring case), each
 * once, latest task date first, at most 5, without the exact typed text.
 *
 * Scenario: [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00;
 * times of day morning 08 to 12, afternoon 12 to 17, evening 17 to 22.
 */
class TaskFormAddTest {
    private val empty = plan(emptyList())
    private val timesOfDay = StoreFixtures.settings().toUserSettings().timesOfDay

    private fun newForm(): TaskForm = TaskForms.add(empty, afternoon, NEW_ID)

    private fun sent(save: FormSave): List<Action> = assertIs<FormSave.Send>(save).actions

    private fun addedTask(form: TaskForm): TaskDto {
        val actions = sent(form.save(empty, afternoon))
        return assertIs<Action.AddTask>(actions.single()).task
    }

    @Test
    fun `AC-36 a new form starts empty on Today with the Other type defaults`() {
        val form = newForm()

        assertEquals(FormScope.ADD, form.scope)
        assertEquals(NEW_ID, form.taskId)
        assertEquals("", form.title)
        assertEquals(TODAY, form.day)
        assertEquals(DayChip.TODAY, form.dayChip(afternoon))
        assertEquals(TaskType.OTHER, form.type)
        assertEquals(TimeMode.OPEN_FOR_DAY, form.timeMode)
        assertNull(form.time)
        assertEquals(30, form.durationMinutes)
        assertEquals(false, form.anchored)
        assertEquals(Priority.NORMAL, form.priority)
        assertEquals(1, form.energy)
        assertEquals(RepeatRuleDto.None, form.repeat)
        assertEquals(false, form.private)
        assertEquals("", form.note)
    }

    @Test
    fun `AC-36 picking a type fills in that type's defaults`() {
        TaskType.entries.forEach { type ->
            val defaults = TypeDefaults.of(type)
            val form = newForm().withType(type)

            assertEquals(type, form.type)
            assertEquals(defaults.anchored, form.anchored, "anchored for $type")
            assertEquals(defaults.energy.value, form.energy, "energy for $type")
            assertEquals(defaults.timeMode, form.timeMode, "time mode for $type")
            assertEquals(defaults.repeat.toDto(), form.repeat, "repeats for $type")
        }
    }

    @Test
    fun `AC-36 picking an open type after Appointment drops the time`() {
        val form =
            newForm()
                .withType(TaskType.APPOINTMENT)
                .copy(time = LocalTime(9, 0))
                .withType(TaskType.HOUSEHOLD)

        assertEquals(TimeMode.OPEN_FOR_DAY, form.timeMode)
        assertNull(form.time)
        assertEquals(false, form.anchored)
        assertEquals(2, form.energy)
    }

    @Test
    fun `AC-36 picking a type keeps the title the day and the note`() {
        val form =
            newForm()
                .copy(title = "Tandlæge", note = "Husk sygesikringskort")
                .withDayChip(DayChip.TOMORROW, afternoon)
                .withType(TaskType.APPOINTMENT)

        assertEquals("Tandlæge", form.title)
        assertEquals(WEDNESDAY, form.day)
        assertEquals("Husk sygesikringskort", form.note)
    }

    @Test
    fun `AC-36 the Tomorrow chip sets tomorrow`() {
        val form = newForm().withDayChip(DayChip.TOMORROW, afternoon)

        assertEquals(WEDNESDAY, form.day)
        assertEquals(DayChip.TOMORROW, form.dayChip(afternoon))
    }

    @Test
    fun `AC-36 a picked day shows the Pick a day chip`() {
        val form = newForm().withDayChip(DayChip.PICK, afternoon).copy(day = FRIDAY)

        assertEquals(FRIDAY, form.day)
        assertEquals(DayChip.PICK, form.dayChip(afternoon))
    }

    @Test
    fun `AC-36 Pick a day with no day picked yet cannot be saved`() {
        val form = newForm().copy(title = "Tandlæge").withDayChip(DayChip.PICK, afternoon)

        assertNull(form.day)
        assertEquals(setOf(FormProblem.DAY_MISSING), form.problems())
        assertEquals(setOf(FormProblem.DAY_MISSING), assertIs<FormSave.Invalid>(form.save(empty, afternoon)).problems)
    }

    @Test
    fun `AC-36 a blank title cannot be saved`() {
        val form = newForm().copy(title = "   ")

        assertEquals(setOf(FormProblem.TITLE_MISSING), form.problems())
        assertIs<FormSave.Invalid>(form.save(empty, afternoon))
    }

    @Test
    fun `AC-36 a title longer than the server takes cannot be saved`() {
        val atLimit = newForm().copy(title = "a".repeat(MAX_TEXT_BYTES))
        val overLimit = newForm().copy(title = "ø".repeat(MAX_TEXT_BYTES / 2 + 1))

        assertEquals(emptySet(), atLimit.problems())
        assertEquals(setOf(FormProblem.TITLE_TOO_LONG), overLimit.problems())
    }

    @Test
    fun `AC-36 a note longer than the server takes cannot be saved`() {
        val form = newForm().copy(title = "Tandlæge", note = "x".repeat(MAX_TEXT_BYTES + 1))

        assertEquals(setOf(FormProblem.NOTE_TOO_LONG), form.problems())
    }

    @Test
    fun `AC-36 title and day are enough to send AddTask with the type defaults`() {
        val task = addedTask(newForm().copy(title = "Ring til kommunen"))

        assertEquals(Task.create(TaskId(NEW_ID), "Ring til kommunen", TODAY).toDto(), task)
    }

    @Test
    fun `AC-36 an Appointment at 09 00 is sent as Task create makes it with a morning preference`() {
        val form = newForm().copy(title = "Tandlæge").withType(TaskType.APPOINTMENT).copy(time = LocalTime(9, 0))

        val expected =
            Task
                .create(
                    TaskId(NEW_ID),
                    "Tandlæge",
                    TODAY,
                    type = TaskType.APPOINTMENT,
                    time = LocalTime(9, 0),
                    timesOfDay = timesOfDay,
                ).toDto()
        assertEquals(expected, addedTask(form))
        assertEquals(PreferredTime.MORNING, addedTask(form).preferredTime)
    }

    @Test
    fun `AC-36 the helper fields keep their type default`() {
        val task = addedTask(newForm().copy(title = "Tandlæge").withType(TaskType.APPOINTMENT))

        assertEquals(IfNotDone.SUGGEST_FOLLOW_UP, task.ifNotDone)
        assertNull(task.alertHelperAfterMinutes)
    }

    @Test
    fun `AC-36 the fields under More are sent with AddTask`() {
        val weekdays = RepeatRuleDto.Weekdays(listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))
        val form =
            newForm()
                .withType(TaskType.HOUSEHOLD)
                .copy(
                    title = "Støvsuge",
                    day = FRIDAY,
                    priority = Priority.HIGH,
                    energy = 3,
                    durationMinutes = 45,
                    restAfterMinutes = 15,
                    repeat = weekdays,
                    cancelNearNextRepeat = CancelNearNextRepeatDto.Off,
                    doneBy = day(6),
                    autoMoveOff = true,
                    private = true,
                    preferredTime = PreferredTime.EVENING,
                    anchored = true,
                    note = "Også under sofaen",
                )

        val expected =
            Task
                .create(
                    TaskId(NEW_ID),
                    "Støvsuge",
                    FRIDAY,
                    type = TaskType.HOUSEHOLD,
                    preferredTime = PreferredTime.EVENING,
                    duration = 45.minutes,
                    anchored = true,
                    priority = Priority.HIGH,
                    energy = Energy(3),
                    restAfter = 15.minutes,
                    repeat = weekdays.toDomain(),
                    cancelNearNextRepeat = CancelNearNextRepeat.Off,
                    doneBy = day(6),
                    autoMoveOff = true,
                    private = true,
                    note = "Også under sofaen",
                    timesOfDay = timesOfDay,
                ).toDto()
        assertEquals(expected, addedTask(form))
    }

    @Test
    fun `AC-36 the title is saved without surrounding spaces and a blank note as none`() {
        val task = addedTask(newForm().copy(title = "  Tandlæge  ", note = "  "))

        assertEquals("Tandlæge", task.title)
        assertNull(task.note)
    }

    @Test
    fun `AC-36 titles used before are offered while typing`() {
        val plan =
            plan(
                listOf(
                    openTask("a", title = "Vasketøj").copy(date = daysAgo(10)),
                    openTask("b", title = "Vande planter").copy(date = daysAgo(2)),
                    openTask("c", title = "Opvask"),
                ),
            )

        assertEquals(listOf("Vande planter", "Vasketøj"), TaskForms.recentTitles(plan, "va"))
    }

    @Test
    fun `AC-36 no titles are offered before anything is typed`() {
        val plan = plan(listOf(openTask("a", title = "Vasketøj")))

        assertEquals(emptyList(), TaskForms.recentTitles(plan, ""))
        assertEquals(emptyList(), TaskForms.recentTitles(plan, "  "))
    }

    @Test
    fun `AC-36 a title used many times is offered once from its latest use`() {
        val plan =
            plan(
                listOf(
                    openTask("a", title = "Vasketøj").copy(date = daysAgo(9)),
                    openTask("b", title = "Vande planter").copy(date = daysAgo(5)),
                    openTask("c", title = "vasketøj").copy(date = daysAgo(1)),
                ),
            )

        val offered = TaskForms.recentTitles(plan, "VA")

        assertEquals(2, offered.size)
        assertEquals("vasketøj", offered.first())
        assertEquals("Vande planter", offered.last())
    }

    @Test
    fun `AC-36 the exact typed title is not offered again`() {
        val plan = plan(listOf(openTask("a", title = "Vasketøj"), openTask("b", title = "Vasketøj kulørt")))

        assertEquals(listOf("Vasketøj kulørt"), TaskForms.recentTitles(plan, "vasketøj"))
    }

    @Test
    fun `AC-36 at most five titles are offered`() {
        val plan = plan((1..7).map { openTask("t$it", title = "Ting $it").copy(date = daysAgo(it)) })

        val offered = TaskForms.recentTitles(plan, "ting")

        assertEquals(listOf("Ting 1", "Ting 2", "Ting 3", "Ting 4", "Ting 5"), offered)
        assertTrue(offered.none { it == "Ting 6" })
    }

    private companion object {
        const val NEW_ID = "task-new"

        /** The most UTF-8 bytes the server keeps in a title or note (its `AddTask` limit). */
        const val MAX_TEXT_BYTES = 65_535
    }
}
