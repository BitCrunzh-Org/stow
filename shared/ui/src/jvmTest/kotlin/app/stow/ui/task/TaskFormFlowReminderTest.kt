package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.client.views.FormScope
import app.stow.domain.Now
import app.stow.domain.RemindBefore
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T-11 the reminder fields of the add and edit sheet's state holder (spec 004 AC-2 with AC-1's fields: "Remind"
 * for a task with a time, an own reminder time for a task open for the day, both under "More"; "Only this time"
 * can change the own reminder time for that time). The saving rules are `TaskForm.save` in `shared/client`
 * (`TaskFormReminderTest`); these tests pin that the sheet carries the fields through to the queue.
 *
 * API assumed: `TaskForm.remindBefore: RemindBefore = RemindBefore.AT_TIME` and `TaskForm.ownReminder:
 * LocalTime? = null` (T-11, `shared/client`). The fields under More report the whole form through the existing
 * `change(form)`, so `TaskFormFlow` needs no new function.
 *
 * Today is Tuesday 15 December 2026, 15:00. The plan: a daily walk ("Gåtur", open for the day, own reminder
 * 08:00) and daily vitamins at 08:00 ("Vitaminer"), each once today.
 */
class TaskFormFlowReminderTest {
    private val now: Now = at(15, 0)
    private val eight = LocalTime(8, 0)
    private val halfPastNine = LocalTime(9, 30)

    private val walk = openTask("walk", "Gåtur", repeat = RepeatRuleDto.Daily).copy(ownReminder = eight)
    private val pill = fixedTask("pill", "Vitaminer", eight).copy(repeat = RepeatRuleDto.Daily)

    private lateinit var queue: FakeQueue

    private fun flow(walkChanges: OccurrenceOverridesDto? = null): TaskFormFlow {
        val tasks = listOf(walk, pill)
        val occurrences = listOf(occurrenceOf(walk).copy(overrides = walkChanges), occurrenceOf(pill))
        queue = FakeQueue(copyWith(tasks, occurrences)) { now }
        return TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-1" }
    }

    private fun TaskFormFlow.form() = assertNotNull(state.value.form)

    private fun onlyThisTime(flow: TaskFormFlow): TaskFormFlow {
        flow.openEdit("occ-walk")
        flow.chooseScope(FormScope.ONCE)
        return flow
    }

    @Test
    fun `AC-2 a new task with an own reminder sends it with AddTask`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Ring til Mor")
            flow.showMore()
            flow.change(flow.form().copy(ownReminder = halfPastNine))

            flow.save()

            val added = assertIs<Action.AddTask>(queue.enqueued.single())
            assertEquals(halfPastNine, added.task.ownReminder)
            assertNull(flow.state.value.form)
        }

    @Test
    fun `AC-2 a new task with a time sends its Remind choice with AddTask`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Tandlæge")
            flow.time(LocalTime(10, 0))
            flow.showMore()
            flow.change(flow.form().copy(remindBefore = RemindBefore.MIN_15))

            flow.save()

            val added = assertIs<Action.AddTask>(queue.enqueued.single())
            assertEquals(LocalTime(10, 0), added.task.time)
            assertEquals(RemindBefore.MIN_15, added.task.remindBefore)
        }

    @Test
    fun `AC-2 an own reminder picked before a time is added is not saved with the time`() =
        runBlocking {
            val flow = flow()
            flow.openAdd()
            flow.title("Tandlæge")
            flow.change(flow.form().copy(ownReminder = halfPastNine))
            flow.time(LocalTime(10, 0))

            flow.save()

            val added = assertIs<Action.AddTask>(queue.enqueued.single())
            assertNull(added.task.ownReminder)
        }

    @Test
    fun `AC-2 This and all later times opens with the own reminder of the task`() {
        val flow = flow()
        flow.openEdit("occ-walk")

        flow.chooseScope(FormScope.SERIES)

        assertEquals(eight, flow.form().ownReminder)
    }

    @Test
    fun `AC-2 This and all later times sends a changed own reminder with EditTask`() =
        runBlocking {
            val flow = flow()
            flow.openEdit("occ-walk")
            flow.chooseScope(FormScope.SERIES)
            flow.change(flow.form().copy(ownReminder = halfPastNine))

            flow.save()

            val expected = Action.EditTask("action-1", walk.copy(ownReminder = halfPastNine))
            assertEquals(listOf<Action>(expected), queue.enqueued)
        }

    @Test
    fun `AC-2 Only this time opens with the own reminder this time has`() {
        val flow = onlyThisTime(flow(OccurrenceOverridesDto(ownReminder = halfPastNine)))

        assertEquals(halfPastNine, flow.form().ownReminder)
    }

    @Test
    fun `AC-2 Only this time sends a changed own reminder with EditOccurrence`() =
        runBlocking {
            val flow = onlyThisTime(flow())
            flow.change(flow.form().copy(ownReminder = halfPastNine))

            flow.save()

            val expected = Action.EditOccurrence("action-1", walk.id, TODAY, ownReminder = halfPastNine)
            assertEquals(listOf<Action>(expected), queue.enqueued)
        }

    @Test
    fun `AC-2 Only this time keeps the own reminder changed for this time when the title changes`() =
        runBlocking {
            val flow = onlyThisTime(flow(OccurrenceOverridesDto(ownReminder = halfPastNine)))
            flow.title("Kort gåtur")

            flow.save()

            val expected =
                Action.EditOccurrence("action-1", walk.id, TODAY, title = "Kort gåtur", ownReminder = halfPastNine)
            assertEquals(listOf<Action>(expected), queue.enqueued)
        }

    @Test
    fun `AC-2 Only this time saved unchanged keeps the own reminder changed for this time`() =
        runBlocking {
            val flow = onlyThisTime(flow(OccurrenceOverridesDto(ownReminder = halfPastNine)))

            flow.save()

            assertEquals(emptyList(), queue.enqueued)
        }
}
