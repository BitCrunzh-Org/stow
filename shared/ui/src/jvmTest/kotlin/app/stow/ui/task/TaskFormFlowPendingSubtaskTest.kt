package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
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
import kotlin.test.assertTrue

/**
 * Review follow-up to T-4 (spec 006 AC-8, with AC-1's limits): text typed in the "Tilføj delopgave" field
 * (`TaskFormState.newSubtaskText`) but not added with the add button is not lost when the user saves. On save,
 * a pending text that is not blank, at most 80 characters trimmed, on a task with fewer than 20 subtasks, is
 * added trimmed as the last subtask with a fresh id and saved with the task, in every scope: `ADD` in
 * `AddTask`, `SERIES` in `EditTask`, `ONCE` as the whole task's `EditTask`. A blank or too long pending text,
 * or one on a full task, adds nothing (the rest is still saved).
 *
 * On the JVM over [FakeQueue]; today is Tuesday 15 December 2026, 15:00. The API is described in
 * [TaskFormFlowSubtasksTest].
 */
class TaskFormFlowPendingSubtaskTest {
    private val now: Now = at(15, 0)

    private val shoes = SubtaskDto("sub-shoes", "Tag sko på")
    private val keys = SubtaskDto("sub-keys", "Find nøgler")

    private val walk = openTask("walk", "Gåtur", repeat = RepeatRuleDto.Daily).copy(subtasks = listOf(shoes, keys))

    private lateinit var queue: FakeQueue

    private fun flow(): TaskFormFlow {
        queue = FakeQueue(copyWith(listOf(walk), listOf(occurrenceOf(walk)))) { now }
        return TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-1" }
    }

    private fun adding(): TaskFormFlow {
        val flow = flow()
        flow.openAdd()
        flow.title("Rydde op")
        flow.showMore()
        return flow
    }

    private fun editing(scope: FormScope): TaskFormFlow {
        val flow = flow()
        flow.openEdit("occ-walk")
        flow.chooseScope(scope)
        flow.showMore()
        return flow
    }

    private fun TaskFormFlow.add(title: String) {
        newSubtaskText(title)
        addSubtask()
    }

    private fun added(): List<SubtaskDto> = assertIs<Action.AddTask>(queue.enqueued.single()).task.subtasks

    private fun wholeTask(): List<SubtaskDto> {
        val edits = queue.enqueued.filterIsInstance<Action.EditTask>()
        return assertNotNull(edits.singleOrNull(), queue.enqueued.toString()).task.subtasks
    }

    @Test
    fun `AC-8 a new task saves the text left in the Tilfoej delopgave field as its subtask`() =
        runBlocking {
            val flow = adding()
            flow.newSubtaskText("Støvsug")

            flow.save()

            val sent = added().single()
            assertEquals("Støvsug", sent.title)
            assertTrue(sent.id.isNotBlank(), sent.id)
        }

    @Test
    fun `AC-8 the text left in the field is saved last after the added subtasks with its own id`() =
        runBlocking {
            val flow = adding()
            flow.add("Støvsug")
            val first = assertNotNull(flow.state.value.form).subtasks.single()
            flow.newSubtaskText("Tør støv af")

            flow.save()

            val sent = added()
            assertEquals(listOf("Støvsug", "Tør støv af"), sent.map { it.title })
            assertEquals(first, sent.first())
            assertTrue(sent.last().id.isNotBlank() && sent.last().id != first.id, sent.toString())
        }

    @Test
    fun `AC-8 the text left in the field is saved trimmed`() =
        runBlocking {
            val flow = adding()
            flow.newSubtaskText("  Tør støv af  ")

            flow.save()

            assertEquals(listOf("Tør støv af"), added().map { it.title })
        }

    @Test
    fun `AC-8 text of 80 characters left in the field is saved`() =
        runBlocking {
            val flow = adding()
            flow.newSubtaskText("a".repeat(80))

            flow.save()

            assertEquals(listOf("a".repeat(80)), added().map { it.title })
        }

    @Test
    fun `AC-8 a blank Tilfoej delopgave field adds no subtask on save`() =
        runBlocking {
            val flow = adding()
            flow.newSubtaskText("   ")

            flow.save()

            assertEquals(emptyList(), added())
        }

    @Test
    fun `AC-8 text over 80 characters left in the field adds no subtask on save`() =
        runBlocking {
            val flow = adding()
            flow.add("Støvsug")
            flow.newSubtaskText("a".repeat(81))

            flow.save()

            assertEquals(listOf("Støvsug"), added().map { it.title })
        }

    @Test
    fun `AC-8 text left in the field of a task with 20 subtasks adds no 21st on save`() =
        runBlocking {
            val flow = adding()
            (1..20).forEach { flow.add("Trin $it") }
            flow.newSubtaskText("Trin 21")

            flow.save()

            assertEquals((1..20).map { "Trin $it" }, added().map { it.title })
        }

    @Test
    fun `AC-8 editing the whole task saves the text left in the field as its last subtask`() =
        runBlocking {
            val flow = editing(FormScope.SERIES)
            flow.newSubtaskText("Tag jakke på")

            flow.save()

            val sent = wholeTask()
            assertEquals(listOf(shoes, keys), sent.take(2))
            val pending = sent.drop(2).single()
            assertEquals("Tag jakke på", pending.title)
            assertTrue(pending.id.isNotBlank() && pending.id != shoes.id && pending.id != keys.id, pending.id)
        }

    @Test
    fun `AC-8 Only this time saves the text left in the field for the whole task with EditTask`() =
        runBlocking {
            val flow = editing(FormScope.ONCE)
            flow.newSubtaskText("Tag jakke på")

            flow.save()

            val sent = wholeTask()
            assertEquals(listOf(shoes, keys), sent.take(2))
            assertEquals("Tag jakke på", sent.drop(2).single().title)
        }

    @Test
    fun `AC-8 Only this time with a blank Tilfoej delopgave field sends no EditTask`() =
        runBlocking {
            val flow = editing(FormScope.ONCE)
            flow.title("Gåtur i skoven")
            flow.newSubtaskText("  ")

            flow.save()

            assertTrue(queue.enqueued.none { it is Action.EditTask }, queue.enqueued.toString())
        }
}
