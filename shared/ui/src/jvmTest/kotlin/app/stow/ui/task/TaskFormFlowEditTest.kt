package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.client.views.DayChip
import app.stow.client.views.FormScope
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-25 the edit sheet's state holder (spec 003 AC-37 Edit, with AC-48's one-time edit; Views "Actions on a
 * task"; Tasks "Task status and repetition" rule 5). The API is described in [TaskFormFlowAddTest]; the task
 * sheet of T-26 calls `openEdit(occurrenceId)` from its Edit button. The forms come from T-14's
 * `TaskForms.editAsks`, `editSeries` and `editOnce`, and the actions from `TaskForm.save` (tested in
 * `shared/client`).
 *
 * Today is Tuesday 15 December 2026, 15:00. The plan: a daily walk ("Gåtur", open for the day), daily
 * medicine at 20:00 ("Medicin", Anchored) and laundry ("Vasketøj", does not repeat), each once today.
 *
 * "Only this time" moving an Anchored task first asks to unanchor it (as T-14's `FormSave.AskUnanchor`
 * does, like dragging in AC-31), with the Week view's question words. "This and all later times" is sent as
 * T-14's `TaskForm.save` makes it; whether a new first day of an Anchored series must ask is not pinned here.
 */
class TaskFormFlowEditTest {
    private val now: Now = at(15, 0)

    private val walk = openTask("walk", "Gåtur", repeat = RepeatRuleDto.Daily)
    private val medicine =
        fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true).copy(repeat = RepeatRuleDto.Daily)
    private val laundry = openTask("laundry", "Vasketøj")

    private lateinit var queue: FakeQueue

    private fun flow(): TaskFormFlow {
        val tasks = listOf(walk, medicine, laundry)
        queue = FakeQueue(copyWith(tasks, tasks.map { occurrenceOf(it) })) { now }
        return TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-1" }
    }

    private fun TaskFormFlow.form() = assertNotNull(state.value.form)

    /** The flow with the "Only this time" form of [occurrenceId] open. */
    private fun onlyThisTime(occurrenceId: String): TaskFormFlow {
        val flow = flow()
        flow.openEdit(occurrenceId)
        flow.chooseScope(FormScope.ONCE)
        return flow
    }

    @Test
    fun `AC-37 Edit on a repeating task first asks Only this time or This and all later times`() {
        val flow = flow()

        flow.openEdit("occ-walk")

        assertEquals("occ-walk", flow.state.value.askScopeFor)
        assertNull(flow.state.value.form)
    }

    @Test
    fun `AC-37 Edit on a task that does not repeat opens its fields at once`() {
        val flow = flow()

        flow.openEdit("occ-laundry")

        assertNull(flow.state.value.askScopeFor)
        assertEquals(FormScope.SERIES, flow.form().scope)
        assertEquals("Vasketøj", flow.form().title)
    }

    @Test
    fun `AC-37 This and all later times opens the fields of the series`() {
        val flow = flow()
        flow.openEdit("occ-walk")

        flow.chooseScope(FormScope.SERIES)

        assertNull(flow.state.value.askScopeFor)
        assertEquals(FormScope.SERIES, flow.form().scope)
        assertEquals("Gåtur", flow.form().title)
        assertEquals(RepeatRuleDto.Daily, flow.form().repeat)
    }

    @Test
    fun `AC-37 This and all later times sends EditTask`() =
        runBlocking {
            val flow = flow()
            flow.openEdit("occ-walk")
            flow.chooseScope(FormScope.SERIES)
            flow.title("Lang gåtur")

            flow.save()

            assertEquals(listOf<Action>(Action.EditTask("action-1", walk.copy(title = "Lang gåtur"))), queue.enqueued)
            assertNull(flow.state.value.form)
        }

    @Test
    fun `AC-37 editing a task that does not repeat sends EditTask`() =
        runBlocking {
            val flow = flow()
            flow.openEdit("occ-laundry")
            flow.dayChip(DayChip.TOMORROW)

            flow.save()

            val sent = assertIs<Action.EditTask>(queue.enqueued.single())
            assertEquals(laundry.id, sent.task.id)
            assertEquals(WEDNESDAY, sent.task.date)
        }

    @Test
    fun `AC-37 a task with a time shows its time without Add time`() {
        val flow = flow()
        flow.openEdit("occ-medicine")

        flow.chooseScope(FormScope.SERIES)

        assertTrue(flow.state.value.timeShown)
        assertEquals(LocalTime(20, 0), flow.form().time)
    }

    @Test
    fun `AC-37 saving an edit with nothing changed sends nothing and closes`() =
        runBlocking {
            val flow = flow()
            flow.openEdit("occ-laundry")
            assertNotNull(flow.state.value.form)

            flow.save()

            assertEquals(emptyList(), queue.enqueued)
            assertNull(flow.state.value.form)
        }

    @Test
    fun `AC-37 an edit with a blank title is not saved`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.openEdit("occ-laundry")
            flow.title("")

            flow.save()

            assertEquals(emptyList(), queue.enqueued)
            assertNotNull(flow.state.value.form)
        }

    @Test
    fun `AC-37 closing the question sends nothing`() {
        val flow = flow()
        flow.openEdit("occ-walk")
        assertEquals("occ-walk", flow.state.value.askScopeFor)

        flow.close()

        assertNull(flow.state.value.askScopeFor)
        assertNull(flow.state.value.form)
        assertEquals(emptyList(), queue.enqueued)
    }

    @Test
    fun `AC-37 editing a time that is no longer in the plan opens nothing`() {
        val flow = flow()

        flow.openEdit("occ-gone")

        assertNull(flow.state.value.askScopeFor)
        assertNull(flow.state.value.form)
    }

    @Test
    fun `AC-48 Only this time opens the fields of this time`() {
        val flow = onlyThisTime("occ-walk")

        assertNull(flow.state.value.askScopeFor)
        assertEquals(FormScope.ONCE, flow.form().scope)
        assertEquals(TODAY, flow.form().repeatDate)
        assertEquals("Gåtur", flow.form().title)
        assertEquals(TODAY, flow.form().day)
    }

    @Test
    fun `AC-48 Only this time sends EditOccurrence`() =
        runBlocking {
            val flow = onlyThisTime("occ-walk")
            flow.title("Gåtur i skoven")

            flow.save()

            val expected = Action.EditOccurrence("action-1", walk.id, TODAY, title = "Gåtur i skoven")
            assertEquals(listOf<Action>(expected), queue.enqueued)
            assertNull(flow.state.value.form)
        }

    @Test
    fun `AC-48 a changed energy only this time is sent with EditOccurrence`() =
        runBlocking {
            val flow = onlyThisTime("occ-walk")
            flow.showMore()
            flow.change(flow.form().copy(energy = 3))

            flow.save()

            assertEquals(listOf<Action>(Action.EditOccurrence("action-1", walk.id, TODAY, energy = 3)), queue.enqueued)
        }

    @Test
    fun `AC-37 a new day only this time sends MoveByHand`() =
        runBlocking {
            val flow = onlyThisTime("occ-walk")
            flow.dayChip(DayChip.PICK)
            flow.pickDay(FRIDAY)

            flow.save()

            assertEquals(listOf<Action>(Action.MoveByHand("action-1", walk.id, TODAY, FRIDAY, null)), queue.enqueued)
        }

    @Test
    fun `AC-37 a new title and time only this time sends EditOccurrence and then MoveByHand`() =
        runBlocking {
            val flow = onlyThisTime("occ-walk")
            flow.title("Gåtur i skoven")
            flow.showTime()
            flow.time(LocalTime(17, 0))

            flow.save()

            val expected =
                listOf(
                    Action.EditOccurrence("action-1", walk.id, TODAY, title = "Gåtur i skoven"),
                    Action.MoveByHand("action-2", walk.id, TODAY, TODAY, LocalTime(17, 0)),
                )
            assertEquals(expected, queue.enqueued)
        }

    @Test
    fun `AC-37 a new day only this time for an Anchored task asks to unanchor first`() =
        runBlocking {
            val flow = onlyThisTime("occ-medicine")
            flow.dayChip(DayChip.PICK)
            flow.pickDay(FRIDAY)

            flow.save()

            val ask = assertNotNull(flow.state.value.askUnanchor)
            assertEquals(medicine.id, ask.taskId)
            assertEquals("Medicin", ask.title)
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-37 yes to unanchor sends Unanchor and then the move`() =
        runBlocking {
            val flow = onlyThisTime("occ-medicine")
            flow.dayChip(DayChip.PICK)
            flow.pickDay(FRIDAY)
            flow.save()

            flow.answerUnanchor(true)

            val expected =
                listOf(
                    Action.Unanchor("action-1", medicine.id),
                    Action.MoveByHand("action-2", medicine.id, TODAY, FRIDAY, LocalTime(20, 0)),
                )
            assertEquals(expected, queue.enqueued)
            assertNull(flow.state.value.askUnanchor)
            assertNull(flow.state.value.form)
        }

    @Test
    fun `AC-37 no to unanchor keeps the Anchored task on its day and sends only the other changes`() =
        runBlocking {
            val flow = onlyThisTime("occ-medicine")
            flow.title("Medicin efter aftensmad")
            flow.dayChip(DayChip.PICK)
            flow.pickDay(FRIDAY)
            flow.save()

            flow.answerUnanchor(false)

            val expected = Action.EditOccurrence("action-1", medicine.id, TODAY, title = "Medicin efter aftensmad")
            assertEquals(listOf<Action>(expected), queue.enqueued)
            assertEquals(TODAY, assertNotNull(queue.plan.value).occurrences.single { it.taskId == medicine.id }.date)
            assertNull(flow.state.value.askUnanchor)
        }

    @Test
    fun `AC-48 a new title only this time for an Anchored task is sent without asking`() =
        runBlocking {
            val flow = onlyThisTime("occ-medicine")
            flow.title("Medicin efter aftensmad")

            flow.save()

            assertNull(flow.state.value.askUnanchor)
            val expected = Action.EditOccurrence("action-1", medicine.id, TODAY, title = "Medicin efter aftensmad")
            assertEquals(listOf<Action>(expected), queue.enqueued)
        }

    @Test
    fun `AC-48 Only this time leaves the series as it is`() =
        runBlocking {
            val flow = onlyThisTime("occ-walk")
            flow.title("Gåtur i skoven")

            flow.save()

            assertIs<Action.EditOccurrence>(queue.enqueued.single())
            val plan = assertNotNull(queue.plan.value)
            assertEquals("Gåtur", plan.tasks.single { it.id == walk.id }.title)
        }
}
