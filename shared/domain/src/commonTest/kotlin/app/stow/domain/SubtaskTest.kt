package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Slice 006 T-1 subtasks on a task (spec 006 AC-1; plan 006 `shared/domain`:
 * "`Subtask(id, title)`; `Task.subtasks: List<Subtask>`; validation (0–20,
 * 1–80 chars)"; *Tasks* "Subtasks").
 *
 * Expected API (the plan names the types; the rest is fixed here):
 *
 *     data class Subtask(val id: String, val title: String)
 *     Task(..., val ownReminder: LocalTime? = null, val subtasks: List<Subtask> = emptyList())
 *     Task.create(..., subtasks: List<Subtask> = emptyList())
 *
 * - [Subtask] refuses with [IllegalArgumentException] a blank id and a title
 *   whose trimmed length is not 1 to 80 characters. The length is counted
 *   after trimming (spec: "1 to 80 characters (trimmed)"); trimming itself
 *   is done where a title enters the system (`SubtaskDto.toDomain()`).
 * - [Task] refuses more than 20 subtasks and two subtasks with the same id
 *   (each has a stable id, so done marks name exactly one subtask).
 * - The list is ordered and belongs to the task, not to one occurrence.
 *
 * Scenario: the user adds "Clean the kitchen" on Monday 14 December 2026 and
 * breaks it down into small steps.
 */
class SubtaskTest {
    private val monday = LocalDate(2026, 12, 14)

    private fun kitchen(subtasks: List<Subtask> = emptyList()): Task =
        Task.create(
            id = TaskId("task-kitchen"),
            title = "Clean the kitchen",
            date = monday,
            type = TaskType.HOUSEHOLD,
            subtasks = subtasks,
        )

    private fun steps(n: Int): List<Subtask> = (1..n).map { Subtask(id = "s$it", title = "Step $it") }

    // ---- The list on a task ----

    @Test
    fun `AC-1 a task has no subtasks by default`() {
        assertEquals(emptyList(), kitchen().subtasks)
    }

    @Test
    fun `AC-1 a task keeps its subtasks in the order given`() {
        val list =
            listOf(
                Subtask("s-dishes", "Wash the dishes"),
                Subtask("s-bench", "Wipe the bench"),
                Subtask("s-floor", "Sweep the floor"),
            )

        assertEquals(list, kitchen(list).subtasks)
    }

    @Test
    fun `AC-1 a task can have 20 subtasks`() {
        assertEquals(20, kitchen(steps(20)).subtasks.size)
    }

    @Test
    fun `AC-1 a task with 21 subtasks is refused`() {
        assertFailsWith<IllegalArgumentException> { kitchen(steps(21)) }
    }

    @Test
    fun `AC-1 the constructor also refuses 21 subtasks`() {
        val task = kitchen()

        assertFailsWith<IllegalArgumentException> { task.copy(subtasks = steps(21)) }
    }

    @Test
    fun `AC-1 two subtasks with the same id are refused`() {
        val twins = listOf(Subtask("s1", "Wash the dishes"), Subtask("s1", "Sweep the floor"))

        assertFailsWith<IllegalArgumentException> { kitchen(twins) }
    }

    @Test
    fun `AC-1 two subtasks with the same title but different ids are allowed`() {
        val list = listOf(Subtask("s1", "Rinse"), Subtask("s2", "Rinse"))

        assertEquals(list, kitchen(list).subtasks)
    }

    @Test
    fun `AC-1 subtasks change nothing else about the task`() {
        val without = kitchen()
        val with = kitchen(steps(3))

        assertEquals(without, with.copy(subtasks = emptyList()))
    }

    // ---- One subtask ----

    @Test
    fun `AC-1 a subtask has a stable id and a title`() {
        val step = Subtask(id = "s-dishes", title = "Wash the dishes")

        assertEquals("s-dishes", step.id)
        assertEquals("Wash the dishes", step.title)
    }

    @Test
    fun `AC-1 a subtask title of 1 character is accepted`() {
        assertEquals("x", Subtask("s1", "x").title)
    }

    @Test
    fun `AC-1 a subtask title of 80 characters is accepted`() {
        val title = "a".repeat(80)

        assertEquals(title, Subtask("s1", title).title)
    }

    @Test
    fun `AC-1 a subtask title of 81 characters is refused`() {
        assertFailsWith<IllegalArgumentException> { Subtask("s1", "a".repeat(81)) }
    }

    @Test
    fun `AC-1 an empty subtask title is refused`() {
        assertFailsWith<IllegalArgumentException> { Subtask("s1", "") }
    }

    @Test
    fun `AC-1 a subtask title of only spaces is refused`() {
        assertFailsWith<IllegalArgumentException> { Subtask("s1", "   ") }
    }

    @Test
    fun `AC-1 the title length is counted after trimming`() {
        val title = "  " + "a".repeat(80) + " "

        assertTrue(Subtask("s1", title).title.trim().length == 80)
    }

    @Test
    fun `AC-1 a subtask with a blank id is refused`() {
        assertFailsWith<IllegalArgumentException> { Subtask("", "Wash the dishes") }
        assertFailsWith<IllegalArgumentException> { Subtask("  ", "Wash the dishes") }
    }
}
