package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.DayChip
import app.stow.client.views.FormProblem
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForms
import app.stow.domain.Now
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.TypeDefaults
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import app.stow.ui.week.WeekUiFixtures.on
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-25 the add sheet's state holder (spec 003 AC-36; Views "Task actions and adding a task" — Adding a task;
 * Tasks "Task fields", "Task types"). On the JVM over [FakeQueue] (the real `LocalApply` over a server copy).
 * The form rules (defaults per type, validation, recent titles, the actions a save sends) are T-14's
 * `TaskForm` and `TaskForms` in `shared/client` and tested there; these tests pin how the sheet uses them.
 * Today is Tuesday 15 December 2026, 15:00. The plan: laundry ("Vasketøj") today and watering the plants
 * ("Vande blomster") on Thursday.
 *
 * API (names chosen here), package `app.stow.ui.task`:
 * - `data class TaskFormState(form: TaskForm? = null, askScopeFor: String? = null, dayChip: DayChip =
 *    DayChip.TODAY, recentTitles: List<String> = emptyList(), timeShown: Boolean = false,
 *    moreShown: Boolean = false, problems: Set<FormProblem> = emptySet(),
 *    askUnanchor: FormSave.AskUnanchor? = null)`: `form` is null while no sheet is open; `askScopeFor` is the
 *   occurrence id while Edit asks "Only this time" or "This and all later times" (AC-37); `dayChip` the chip
 *   shown as chosen (`form.dayChip(now)`); `recentTitles` the titles offered for what is typed
 *   (`TaskForms.recentTitles`); `timeShown` after "Add time" (or when the form has a time); `moreShown`
 *   after "More"; `problems` why the last save was refused, gone again when the form changes;
 *   `askUnanchor` the question before "Only this time" moves an Anchored task (see [TaskFormFlowEditTest]).
 * - `class TaskFormFlow(plan: StateFlow<ShownPlan?>, now: () -> Now, enqueue: suspend (Action) -> Action,
 *    newTaskId: () -> String)` with `val state: StateFlow<TaskFormState>` and
 *   `fun openAdd()` (the plus button: `TaskForms.add` with a new id from `newTaskId`),
 *   `fun openAddAt(day: LocalDate, time: LocalTime)` (an empty calendar slot, AC-26: that day, fixed at that
 *   time), `fun openEdit(occurrenceId: String)`, `fun chooseScope(scope: FormScope)`,
 *   `fun title(text: String)`, `fun pickTitle(title: String)`, `fun dayChip(chip: DayChip)`,
 *   `fun pickDay(date: LocalDate)`, `fun type(type: TaskType)` (`TaskForm.withType`), `fun showTime()`,
 *   `fun time(time: LocalTime?)` (a time makes the task fixed at it; null makes it open for the day again),
 *   `fun showMore()`, `fun change(form: TaskForm)` (a field under More changed), `suspend fun save()`
 *   (`TaskForm.save`: sends the actions in order and closes, or keeps the sheet open with the problems),
 *   `suspend fun answerUnanchor(yes: Boolean)` and `fun close()` (sends nothing).
 *   The app passes a random UUID string as `newTaskId`.
 */
class TaskFormFlowAddTest {
    private val now: Now = at(15, 0)

    private val laundry = openTask("laundry", "Vasketøj")
    private val plants = openTask("plants", "Vande blomster").copy(date = THURSDAY)

    private lateinit var queue: FakeQueue
    private var ids = 0

    private fun flow(): TaskFormFlow {
        val copy = copyWith(listOf(laundry, plants), listOf(occurrenceOf(laundry), on(plants, THURSDAY)))
        queue = FakeQueue(copy) { now }
        return TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-${++ids}" }
    }

    private fun shownPlan(): ShownPlan = assertNotNull(queue.plan.value)

    private fun TaskFormFlow.form() = assertNotNull(state.value.form)

    private fun added(): Action.AddTask = assertIs<Action.AddTask>(queue.enqueued.single())

    @Test
    fun `AC-36 no sheet is open until the plus button is tapped`() {
        val flow = flow()

        assertNull(flow.state.value.form)
        assertNull(flow.state.value.askScopeFor)
    }

    @Test
    fun `AC-36 the plus button opens an empty form on Today with the Other type defaults`() {
        val flow = flow()

        flow.openAdd()

        assertEquals(TaskForms.add(shownPlan(), now, "task-new-1"), flow.state.value.form)
        assertEquals(FormScope.ADD, flow.form().scope)
        assertEquals("", flow.form().title)
        assertEquals(TODAY, flow.form().day)
        assertEquals(DayChip.TODAY, flow.state.value.dayChip)
    }

    @Test
    fun `AC-36 the other fields stay hidden until Add time or More is tapped`() {
        val flow = flow()

        flow.openAdd()

        assertFalse(flow.state.value.timeShown)
        assertFalse(flow.state.value.moreShown)
    }

    @Test
    fun `AC-36 every new task gets its own id`() {
        val flow = flow()

        flow.openAdd()
        flow.close()
        flow.openAdd()

        assertEquals("task-new-2", flow.form().taskId)
    }

    @Test
    fun `AC-36 the plus button opens the sheet also before the plan is loaded`() {
        val flow = TaskFormFlow(MutableStateFlow<ShownPlan?>(null), { now }, { it }) { "task-new-1" }

        flow.openAdd()

        assertEquals(TODAY, flow.form().day)
        assertEquals(TaskType.OTHER, flow.form().type)
    }

    @Test
    fun `AC-36 an empty calendar slot opens the add sheet with that day and time`() {
        val flow = flow()

        flow.openAddAt(THURSDAY, LocalTime(10, 30))

        val form = flow.form()
        assertEquals(FormScope.ADD, form.scope)
        assertEquals(THURSDAY, form.day)
        assertEquals(TimeMode.FIXED_TIME, form.timeMode)
        assertEquals(LocalTime(10, 30), form.time)
        assertTrue(flow.state.value.timeShown)
        assertEquals(DayChip.PICK, flow.state.value.dayChip)
    }

    @Test
    fun `AC-36 a task added from a calendar slot is sent at that day and time`() =
        runBlocking {
            val flow = flow()
            flow.openAddAt(THURSDAY, LocalTime(10, 30))
            flow.title("Ring til kommunen")

            flow.save()

            val task = added().task
            assertEquals(THURSDAY, task.date)
            assertEquals(TimeMode.FIXED_TIME, task.timeMode)
            assertEquals(LocalTime(10, 30), task.time)
        }

    @Test
    fun `AC-36 titles used before are offered while typing`() {
        val flow = flow()
        flow.openAdd()

        flow.title("Va")

        assertEquals("Va", flow.form().title)
        assertEquals(listOf("Vande blomster", "Vasketøj"), flow.state.value.recentTitles)
    }

    @Test
    fun `AC-36 no titles are offered before anything is typed`() {
        val flow = flow()

        flow.openAdd()

        assertEquals(emptyList(), flow.state.value.recentTitles)
    }

    @Test
    fun `AC-36 picking an offered title fills it in and offers no more`() {
        val flow = flow()
        flow.openAdd()
        flow.title("Va")

        flow.pickTitle("Vasketøj")

        assertEquals("Vasketøj", flow.form().title)
        assertEquals(emptyList(), flow.state.value.recentTitles)
    }

    @Test
    fun `AC-36 picking a type fills in its defaults`() {
        val flow = flow()
        flow.openAdd()
        flow.title("Psykolog")
        val before = flow.form()

        flow.type(TaskType.APPOINTMENT)

        assertEquals(before.withType(TaskType.APPOINTMENT), flow.form())
        val defaults = TypeDefaults.of(TaskType.APPOINTMENT)
        assertEquals(defaults.anchored, flow.form().anchored)
        assertEquals(defaults.energy.value, flow.form().energy)
        assertEquals("Psykolog", flow.form().title)
    }

    @Test
    fun `AC-36 picking Birthday makes the task repeat every year`() {
        val flow = flow()
        flow.openAdd()

        flow.type(TaskType.BIRTHDAY)

        assertEquals(RepeatRuleDto.Yearly, flow.form().repeat)
        assertTrue(flow.form().anchored)
    }

    @Test
    fun `AC-36 the Tomorrow chip sets tomorrow`() {
        val flow = flow()
        flow.openAdd()

        flow.dayChip(DayChip.TOMORROW)

        assertEquals(WEDNESDAY, flow.form().day)
        assertEquals(DayChip.TOMORROW, flow.state.value.dayChip)
    }

    @Test
    fun `AC-36 Pick a day then a picked day sets that day`() {
        val flow = flow()
        flow.openAdd()

        flow.dayChip(DayChip.PICK)
        assertNull(flow.form().day)
        flow.pickDay(FRIDAY)

        assertEquals(FRIDAY, flow.form().day)
        assertEquals(DayChip.PICK, flow.state.value.dayChip)
    }

    @Test
    fun `AC-36 Add time reveals the time`() {
        val flow = flow()
        flow.openAdd()

        flow.showTime()

        assertTrue(flow.state.value.timeShown)
        assertFalse(flow.state.value.moreShown)
    }

    @Test
    fun `AC-36 a picked time makes the task fixed at that time`() {
        val flow = flow()
        flow.openAdd()
        flow.showTime()

        flow.time(LocalTime(9, 30))

        assertEquals(TimeMode.FIXED_TIME, flow.form().timeMode)
        assertEquals(LocalTime(9, 30), flow.form().time)
    }

    @Test
    fun `AC-36 taking the time away makes the task open for the day again`() {
        val flow = flow()
        flow.openAddAt(TODAY, LocalTime(17, 0))

        flow.time(null)

        assertEquals(TimeMode.OPEN_FOR_DAY, flow.form().timeMode)
        assertNull(flow.form().time)
    }

    @Test
    fun `AC-36 More reveals the other fields`() {
        val flow = flow()
        flow.openAdd()

        flow.showMore()

        assertTrue(flow.state.value.moreShown)
    }

    @Test
    fun `AC-36 a field changed under More is kept in the form`() {
        val flow = flow()
        flow.openAdd()
        flow.showMore()

        flow.change(flow.form().copy(priority = Priority.HIGH, private = true, note = "Husk poser"))

        assertEquals(Priority.HIGH, flow.form().priority)
        assertTrue(flow.form().private)
        assertEquals("Husk poser", flow.form().note)
    }

    @Test
    fun `AC-36 title and day are enough to save and send AddTask`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Støvsuge")

            flow.save()

            val task = added().task
            assertEquals("task-new-1", task.id)
            assertEquals("Støvsuge", task.title)
            assertEquals(TODAY, task.date)
            assertEquals(TaskType.OTHER, task.type)
            assertEquals("action-1", added().clientActionId)
        }

    @Test
    fun `AC-36 saving closes the sheet`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Støvsuge")

            flow.save()

            assertNull(flow.state.value.form)
            assertEquals(1, queue.enqueued.size)
        }

    @Test
    fun `AC-36 the added task shows in the plan at once`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Støvsuge")

            flow.save()

            assertTrue(shownPlan().tasks.any { it.title == "Støvsuge" && it.date == TODAY })
        }

    @Test
    fun `AC-36 the fields under More are sent with AddTask`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Støvsuge")
            flow.dayChip(DayChip.TOMORROW)
            flow.type(TaskType.HOUSEHOLD)
            flow.showMore()
            flow.change(flow.form().copy(priority = Priority.HIGH, energy = 3, private = true, note = "Under sengen"))

            flow.save()

            val task = added().task
            assertEquals(WEDNESDAY, task.date)
            assertEquals(TaskType.HOUSEHOLD, task.type)
            assertEquals(Priority.HIGH, task.priority)
            assertEquals(3, task.energy)
            assertTrue(task.private)
            assertEquals("Under sengen", task.note)
        }

    @Test
    fun `AC-36 a blank title is not saved and the sheet stays open saying why`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("   ")

            flow.save()

            assertEquals(emptyList(), queue.enqueued)
            assertNotNull(flow.state.value.form)
            assertEquals(setOf(FormProblem.TITLE_MISSING), flow.state.value.problems)
        }

    @Test
    fun `AC-36 Pick a day without a picked day is not saved`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Støvsuge")
            flow.dayChip(DayChip.PICK)

            flow.save()

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(setOf(FormProblem.DAY_MISSING), flow.state.value.problems)
        }

    @Test
    fun `AC-36 the reason goes again once the title is typed`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.save()
            assertEquals(setOf(FormProblem.TITLE_MISSING), flow.state.value.problems)

            flow.title("Støvsuge")

            assertEquals(emptySet(), flow.state.value.problems)
        }

    @Test
    fun `AC-36 closing the sheet sends nothing`() {
        val flow = flow()
        flow.openAdd()
        flow.title("Støvsuge")
        assertNotNull(flow.state.value.form)

        flow.close()

        assertNull(flow.state.value.form)
        assertEquals(emptyList(), queue.enqueued)
    }

    @Test
    fun `AC-36 a new sheet starts fresh after one was closed`() {
        val flow = flow()
        flow.openAdd()
        flow.title("Va")
        flow.showMore()
        flow.close()

        flow.openAdd()

        assertEquals("", flow.form().title)
        assertEquals(emptyList(), flow.state.value.recentTitles)
        assertFalse(flow.state.value.moreShown)
    }
}
