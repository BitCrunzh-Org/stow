package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
import app.stow.client.views.FormScope
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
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
import kotlin.test.assertTrue

/**
 * T-4 editing subtasks in the add and edit sheet's state holder (spec 006 AC-8: under "More", a "Delopgaver"
 * section with the subtasks, a remove button each and a "Tilføj delopgave" field; also on "Only this time", where
 * changes still apply to the whole task; AC-1 limits 0 to 20 subtasks, titles 1 to 80 characters trimmed; AC-2
 * `AddTask` and `EditTask` carry the list, a renamed subtask keeps its id so its marks survive). On the JVM over
 * [FakeQueue]; today is Tuesday 15 December 2026, 15:00.
 *
 * API assumed (names chosen here):
 * - `shared/client`: `TaskForm.subtasks: List<SubtaskDto> = emptyList()` (last field), filled from the task by
 *   `TaskForms.editSeries` and `TaskForms.editOnce`, empty from `TaskForms.add`. `ADD` saves it in
 *   `AddTask.task.subtasks`, `SERIES` in `EditTask.task.subtasks`. `ONCE` sends a changed list as `EditTask`
 *   (the series task with only `subtasks` changed), next to the `EditOccurrence`/`MoveByHand` for this time;
 *   never as an occurrence override.
 * - `TaskFormState.newSubtaskText: String = ""`: the text in the "Tilføj delopgave" field; a new sheet starts empty.
 * - On `TaskFormFields` (so the screen's `TaskFormActions` reports them too): `newSubtaskText(text: String)`,
 *   `addSubtask()` (adds the field's text, trimmed, at the end with a fresh id and empties the field; nothing when
 *   it is blank, longer than 80 characters trimmed, or the task already has 20), `renameSubtask(id: String,
 *   title: String)` (keeps the id; a blank or too long title is not taken), `removeSubtask(id: String)`.
 *
 * Readings chosen: the spec has no reordering (drag is out of scope; "a subtask can be removed and added
 * again"), so a removed and added again subtask goes to the end and no move controls are pinned. New ids are
 * not injected; they are only checked to be non-blank, distinct, and not the id of any existing subtask.
 */
class TaskFormFlowSubtasksTest {
    private val now: Now = at(15, 0)

    private val shoes = SubtaskDto("sub-shoes", "Tag sko på")
    private val keys = SubtaskDto("sub-keys", "Find nøgler")

    private val walk = openTask("walk", "Gåtur", repeat = RepeatRuleDto.Daily).copy(subtasks = listOf(shoes, keys))

    private lateinit var queue: FakeQueue

    private fun flow(): TaskFormFlow {
        queue = FakeQueue(copyWith(listOf(walk), listOf(occurrenceOf(walk)))) { now }
        return TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-1" }
    }

    private fun TaskFormFlow.form() = assertNotNull(state.value.form)

    private fun TaskFormFlow.subtasks(): List<SubtaskDto> = form().subtasks

    private fun TaskFormFlow.add(title: String) {
        newSubtaskText(title)
        addSubtask()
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

    // The new task

    @Test
    fun `AC-8 a new task starts with no subtasks and an empty Tilfoej delopgave field`() {
        val flow = adding()

        assertEquals(emptyList(), flow.subtasks())
        assertEquals("", flow.state.value.newSubtaskText)
    }

    @Test
    fun `AC-8 typing in the Tilfoej delopgave field shows the text`() {
        val flow = adding()

        flow.newSubtaskText("Støvsug")

        assertEquals("Støvsug", flow.state.value.newSubtaskText)
    }

    @Test
    fun `AC-8 adding puts the typed subtask at the end trimmed and empties the field`() {
        val flow = adding()
        flow.add("Støvsug")

        flow.add("  Tør støv af  ")

        assertEquals(listOf("Støvsug", "Tør støv af"), flow.subtasks().map { it.title })
        assertEquals("", flow.state.value.newSubtaskText)
    }

    @Test
    fun `AC-8 each added subtask gets its own fresh id`() {
        val flow = adding()
        flow.add("Støvsug")
        flow.add("Tør støv af")
        flow.add("Støvsug")

        val ids = flow.subtasks().map { it.id }

        assertTrue(ids.all { it.isNotBlank() }, ids.toString())
        assertEquals(3, ids.toSet().size, ids.toString())
    }

    @Test
    fun `AC-8 a blank Tilfoej delopgave field adds nothing`() {
        val flow = adding()

        flow.add("   ")

        assertEquals(emptyList(), flow.subtasks())
    }

    @Test
    fun `AC-8 a subtask title of 80 characters is added`() {
        val flow = adding()

        flow.add("a".repeat(80))

        assertEquals(listOf("a".repeat(80)), flow.subtasks().map { it.title })
    }

    @Test
    fun `AC-8 a subtask title over 80 characters is not added and the text stays in the field`() {
        val flow = adding()
        val tooLong = "a".repeat(81)

        flow.add(tooLong)

        assertEquals(emptyList(), flow.subtasks())
        assertEquals(tooLong, flow.state.value.newSubtaskText)
    }

    @Test
    fun `AC-8 a task can have 20 subtasks`() {
        val flow = adding()

        (1..20).forEach { flow.add("Trin $it") }

        assertEquals(20, flow.subtasks().size)
    }

    @Test
    fun `AC-8 a 21st subtask is not added`() {
        val flow = adding()
        (1..20).forEach { flow.add("Trin $it") }

        flow.add("Trin 21")

        assertEquals(20, flow.subtasks().size)
        assertTrue(flow.subtasks().none { it.title == "Trin 21" })
    }

    @Test
    fun `AC-8 the remove button takes the subtask out of the list`() {
        val flow = adding()
        flow.add("Støvsug")
        flow.add("Tør støv af")
        val first = flow.subtasks().first()

        flow.removeSubtask(first.id)

        assertEquals(listOf("Tør støv af"), flow.subtasks().map { it.title })
    }

    @Test
    fun `AC-8 a removed subtask added again goes to the end`() {
        val flow = adding()
        flow.add("Støvsug")
        flow.add("Tør støv af")

        flow.removeSubtask(flow.subtasks().first().id)
        flow.add("Støvsug")

        assertEquals(listOf("Tør støv af", "Støvsug"), flow.subtasks().map { it.title })
    }

    @Test
    fun `AC-8 renaming a subtask keeps its id`() {
        val flow = adding()
        flow.add("Støvsug")
        val added = flow.subtasks().single()

        flow.renameSubtask(added.id, "Støvsug stuen")

        assertEquals(listOf(SubtaskDto(added.id, "Støvsug stuen")), flow.subtasks())
    }

    @Test
    fun `AC-8 a subtask cannot be renamed to a blank title`() {
        val flow = adding()
        flow.add("Støvsug")
        val added = flow.subtasks().single()

        flow.renameSubtask(added.id, "  ")

        assertEquals(listOf(added), flow.subtasks())
    }

    @Test
    fun `AC-8 a subtask cannot be renamed to a title over 80 characters`() {
        val flow = adding()
        flow.add("Støvsug")
        val added = flow.subtasks().single()

        flow.renameSubtask(added.id, "a".repeat(81))

        assertEquals(listOf(added), flow.subtasks())
    }

    @Test
    fun `AC-8 the new task is added with its subtasks in order`() =
        runBlocking {
            val flow = adding()
            flow.add("Støvsug")
            flow.add("Tør støv af")
            val expected = flow.subtasks()

            flow.save()

            assertEquals(expected, assertIs<Action.AddTask>(queue.enqueued.single()).task.subtasks)
            assertEquals(listOf("Støvsug", "Tør støv af"), expected.map { it.title })
        }

    @Test
    fun `AC-8 a new sheet starts with an empty Tilfoej delopgave field`() {
        val flow = adding()
        flow.newSubtaskText("Støvsug")
        flow.close()

        flow.openAdd()

        assertEquals("", flow.state.value.newSubtaskText)
        assertEquals(emptyList(), flow.subtasks())
    }

    @Test
    fun `AC-8 subtask changes while no sheet is open do nothing`() {
        val flow = flow()

        flow.newSubtaskText("Støvsug")
        flow.addSubtask()
        flow.removeSubtask(shoes.id)
        flow.renameSubtask(keys.id, "Nøgler")

        assertNull(flow.state.value.form)
    }

    // Editing the whole task

    @Test
    fun `AC-8 editing a task opens with its subtasks in order`() {
        assertEquals(listOf(shoes, keys), editing(FormScope.SERIES).subtasks())
    }

    @Test
    fun `AC-8 a renamed subtask is saved with its old id so its marks survive`() =
        runBlocking {
            val flow = editing(FormScope.SERIES)

            flow.renameSubtask(shoes.id, "Tag gode sko på")
            flow.save()

            val edited = walk.copy(subtasks = listOf(SubtaskDto(shoes.id, "Tag gode sko på"), keys))
            assertEquals(listOf<Action>(Action.EditTask("action-1", edited)), queue.enqueued)
        }

    @Test
    fun `AC-8 a renamed subtask is saved trimmed`() =
        runBlocking {
            val flow = editing(FormScope.SERIES)

            flow.renameSubtask(shoes.id, "  Tag gode sko på  ")
            flow.save()

            val sent = assertIs<Action.EditTask>(queue.enqueued.single())
            assertEquals(listOf(SubtaskDto(shoes.id, "Tag gode sko på"), keys), sent.task.subtasks)
        }

    @Test
    fun `AC-8 a removed subtask is saved without it`() =
        runBlocking {
            val flow = editing(FormScope.SERIES)

            flow.removeSubtask(shoes.id)
            flow.save()

            val edited = walk.copy(subtasks = listOf(keys))
            assertEquals(listOf<Action>(Action.EditTask("action-1", edited)), queue.enqueued)
        }

    @Test
    fun `AC-8 a subtask added to a task gets an id no other subtask has and the others keep theirs`() =
        runBlocking {
            val flow = editing(FormScope.SERIES)

            flow.add("Tag jakke på")
            flow.save()

            val sent = assertIs<Action.EditTask>(queue.enqueued.single()).task.subtasks
            assertEquals(listOf(shoes, keys), sent.take(2))
            val added = sent.drop(2).single()
            assertEquals("Tag jakke på", added.title)
            assertTrue(added.id.isNotBlank() && added.id != shoes.id && added.id != keys.id, added.id)
        }

    @Test
    fun `AC-8 a task with 20 subtasks takes no more`() {
        val full = (1..20).map { SubtaskDto("sub-$it", "Trin $it") }
        queue = FakeQueue(copyWith(listOf(walk.copy(subtasks = full)), listOf(occurrenceOf(walk)))) { now }
        val flow = TaskFormFlow(queue.plan, { now }, queue::enqueue) { "task-new-1" }
        flow.openEdit("occ-walk")
        flow.chooseScope(FormScope.SERIES)

        flow.add("Trin 21")

        assertEquals(full, flow.subtasks())
    }

    // Only this time

    @Test
    fun `AC-8 Only this time opens with the task's subtasks`() {
        assertEquals(listOf(shoes, keys), editing(FormScope.ONCE).subtasks())
    }

    @Test
    fun `AC-8 a subtask added on Only this time is saved for the whole task with EditTask`() =
        runBlocking {
            val flow = editing(FormScope.ONCE)
            flow.add("Tag jakke på")
            val list = flow.subtasks()

            flow.save()

            assertEquals(listOf<Action>(Action.EditTask("action-1", walk.copy(subtasks = list))), queue.enqueued)
            assertEquals(3, list.size)
        }

    @Test
    fun `AC-8 a subtask removed on Only this time is removed from the whole task`() =
        runBlocking {
            val flow = editing(FormScope.ONCE)

            flow.removeSubtask(keys.id)
            flow.save()

            val edited = walk.copy(subtasks = listOf(shoes))
            assertEquals(listOf<Action>(Action.EditTask("action-1", edited)), queue.enqueued)
        }

    @Test
    fun `AC-8 a subtask renamed on Only this time keeps its id for the whole task`() =
        runBlocking {
            val flow = editing(FormScope.ONCE)

            flow.renameSubtask(keys.id, "Find bilnøgler")
            flow.save()

            val edited = walk.copy(subtasks = listOf(shoes, SubtaskDto(keys.id, "Find bilnøgler")))
            assertEquals(listOf<Action>(Action.EditTask("action-1", edited)), queue.enqueued)
        }

    @Test
    fun `AC-8 Only this time sends its own changes for this time and the subtasks for the whole task`() =
        runBlocking {
            val flow = editing(FormScope.ONCE)
            flow.title("Gåtur i skoven")
            flow.removeSubtask(keys.id)

            flow.save()

            val once = queue.enqueued.filterIsInstance<Action.EditOccurrence>().single()
            assertEquals(walk.id, once.taskId)
            assertEquals(TODAY, once.repeatDate)
            assertEquals("Gåtur i skoven", once.title)
            val whole = queue.enqueued.filterIsInstance<Action.EditTask>().single()
            assertEquals(walk.copy(subtasks = listOf(shoes)), whole.task)
            assertEquals(2, queue.enqueued.size)
        }

    @Test
    fun `AC-8 Only this time with the subtasks unchanged sends no EditTask`() =
        runBlocking {
            val flow = editing(FormScope.ONCE)
            flow.title("Gåtur i skoven")

            flow.save()

            assertTrue(queue.enqueued.none { it is Action.EditTask }, queue.enqueued.toString())
        }
}
