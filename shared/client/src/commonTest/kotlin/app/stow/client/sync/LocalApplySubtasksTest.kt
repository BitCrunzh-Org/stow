package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.SubtaskDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.SubtaskFixtures.FILL
import app.stow.client.store.SubtaskFixtures.HANG
import app.stow.client.store.SubtaskFixtures.SORT
import app.stow.client.store.SubtaskFixtures.laundry
import app.stow.client.store.SubtaskFixtures.laundryOn
import app.stow.client.store.SubtaskFixtures.shopping
import app.stow.client.store.SubtaskFixtures.shoppingMonday
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 006 T-3 "Phone store and sync" (AC-9, AC-4, AC-2 client side; plan
 * 006 "shared/client": `LocalApply` for `MarkSubtask` and edits): a tick
 * shows at once, also while offline, and a second tap unticks. Marks belong
 * to one occurrence (task + repeat date): the next repeat starts unticked
 * and a moved occurrence keeps them. An unsent add or edit shows its list at
 * once; dropping a subtask drops its marks, renaming keeps them.
 *
 * A tick follows the server's rules (AC-3): it is left out, and the actions
 * after it still apply, when the task or the subtask is unknown, or the
 * occurrence is not Planned and not Missed within the late-marking limit
 * (3 days here). Ticking an already ticked subtask keeps one mark. A tick
 * never marks the main task and moves nothing.
 *
 * API expected (names chosen here; plan 006 gives none):
 * - `LocalApply.shownPlan(copy, unsent, now)` (slice 003) applies
 *   `Action.MarkSubtask` to `OccurrenceDto.subtasksDone`.
 * - `ShownPlan.subtasks(taskId: String): List<SubtaskDto>`: the shown
 *   task's list in order; empty for a task without subtasks or no such task.
 * - `ShownPlan.subtasksDone(taskId: String, repeatDate: LocalDate): Set<String>`:
 *   the ids ticked on that occurrence that are still in the task's list;
 *   empty when there is no such occurrence.
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen. Laundry repeats
 * every day with three steps: sort, fill the machine, hang up. Shopping has
 * no steps.
 */
class LocalApplySubtasksTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val copy =
        ServerCopy(
            tasks = listOf(laundry, shopping),
            occurrences = listOf(laundryOn(MONDAY, SORT), laundryOn(TUESDAY), shoppingMonday),
            moves = emptyList(),
            settings = settings(),
        )

    private fun shown(
        vararg unsent: Action,
        from: ServerCopy = copy,
    ): ShownPlan = LocalApply.shownPlan(from, unsent.toList(), mondayAfternoon)

    private fun tick(
        subtask: SubtaskDto,
        date: LocalDate = MONDAY,
        taskId: String = "task-laundry",
        id: String = "tick-${subtask.id}",
    ) = Action.MarkSubtask(id, taskId, date, subtask.id, done = true)

    private fun untick(
        subtask: SubtaskDto,
        date: LocalDate = MONDAY,
        id: String = "untick-${subtask.id}",
    ) = Action.MarkSubtask(id, "task-laundry", date, subtask.id, done = false)

    private fun ShownPlan.laundryMarks(date: LocalDate = MONDAY): Set<String> = subtasksDone("task-laundry", date)

    private fun ShownPlan.laundryOccurrence(date: LocalDate): OccurrenceDto {
        val laundry = occurrences.filter { it.taskId == "task-laundry" }
        return laundry.single { it.repeatDate == date }
    }

    private fun copyWith(vararg occurrences: OccurrenceDto): ServerCopy = copy.copy(occurrences = occurrences.toList())

    // ShownPlan exposes the list and the marks

    @Test
    fun `AC-9 the shown plan gives a task's subtasks in order`() {
        val plan = shown()

        assertEquals(listOf(SORT, FILL, HANG), plan.subtasks("task-laundry"))
    }

    @Test
    fun `AC-9 a task without subtasks and an unknown task have none`() {
        val plan = shown()

        assertEquals(emptyList(), plan.subtasks("task-shopping"))
        assertEquals(emptyList(), plan.subtasks("task-gone"))
    }

    @Test
    fun `AC-9 the shown plan gives the marks the server copy has for an occurrence`() {
        val plan = shown()

        assertEquals(setOf(SORT.id), plan.laundryMarks())
        assertEquals(emptySet(), plan.subtasksDone("task-shopping", MONDAY))
        assertEquals(emptySet(), plan.subtasksDone("task-laundry", WEDNESDAY), "no such occurrence")
    }

    @Test
    fun `AC-9 a mark for a subtask the task no longer has is not shown`() {
        val stale = laundryOn(MONDAY, SORT).copy(subtasksDone = listOf(SORT.id, "sub-old"))

        val plan = shown(from = copyWith(stale))

        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    // Ticking and unticking

    @Test
    fun `AC-9 an unsent tick shows the subtask as done at once`() {
        val plan = shown(tick(FILL))

        assertEquals(setOf(SORT.id, FILL.id), plan.laundryMarks())
    }

    @Test
    fun `AC-9 a second tap unticks the subtask`() {
        val plan = shown(tick(FILL), untick(FILL))

        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-9 an unsent untick clears a mark the server copy has`() {
        val plan = shown(untick(SORT))

        assertEquals(emptySet(), plan.laundryMarks())
    }

    @Test
    fun `AC-9 ticking a subtask that is already ticked keeps one mark`() {
        val plan = shown(tick(SORT, id = "a1"), tick(SORT, id = "a2"))

        assertEquals(listOf(SORT.id), plan.laundryOccurrence(MONDAY).subtasksDone)
    }

    @Test
    fun `AC-9 unticking a subtask that is not ticked changes nothing`() {
        val plan = shown(untick(HANG))

        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-9 ticking the last subtask never marks the main task done`() {
        val plan = shown(tick(FILL), tick(HANG))

        assertEquals(setOf(SORT.id, FILL.id, HANG.id), plan.laundryMarks())
        assertEquals(OccurrenceStatus.PLANNED, plan.laundryOccurrence(MONDAY).status)
    }

    @Test
    fun `AC-9 a tick moves nothing and changes nothing else of the occurrence`() {
        val before = shown().laundryOccurrence(MONDAY)

        val plan = shown(tick(FILL))

        val after = plan.laundryOccurrence(MONDAY)
        assertEquals(before.copy(subtasksDone = after.subtasksDone), after)
        assertEquals(shown().moves, plan.moves)
        assertEquals(shown().tasks, plan.tasks)
    }

    // AC-4: marks per occurrence

    @Test
    fun `AC-4 a tick on one day leaves the next repeat unticked`() {
        val plan = shown(tick(FILL), tick(HANG))

        assertEquals(emptySet(), plan.laundryMarks(TUESDAY))
    }

    @Test
    fun `AC-4 a tick on the next repeat leaves today as it was`() {
        val plan = shown(tick(HANG, date = TUESDAY))

        assertEquals(setOf(HANG.id), plan.laundryMarks(TUESDAY))
        assertEquals(setOf(SORT.id), plan.laundryMarks(MONDAY))
    }

    @Test
    fun `AC-4 a repeat the phone makes for a new task starts unticked`() {
        val ironing = laundry.copy(id = "task-ironing", title = "Stryg")
        val plan =
            shown(
                Action.AddTask("a1", ironing),
                Action.MarkSubtask("a2", "task-ironing", MONDAY, SORT.id, done = true),
            )

        assertEquals(setOf(SORT.id), plan.subtasksDone("task-ironing", MONDAY))
        assertEquals(emptySet(), plan.subtasksDone("task-ironing", TUESDAY))
    }

    @Test
    fun `AC-4 an occurrence moved by hand keeps its marks`() {
        val plan = shown(tick(FILL), Action.MoveByHand("a1", "task-laundry", MONDAY, toDate = WEDNESDAY, toTime = null))

        assertEquals(WEDNESDAY, plan.laundryOccurrence(MONDAY).date)
        assertEquals(setOf(SORT.id, FILL.id), plan.laundryMarks(MONDAY))
    }

    /** Shopping as a one-off task with two steps, the list ticked today. */
    private val listStep = SubtaskDto("sub-list", "Skriv liste")
    private val bagStep = SubtaskDto("sub-bag", "Tag poser med")
    private val shoppingCopy =
        copy.copy(
            tasks = listOf(laundry, shopping.copy(subtasks = listOf(listStep, bagStep))),
            occurrences = listOf(laundryOn(MONDAY, SORT), shoppingMonday.copy(subtasksDone = listOf(listStep.id))),
        )

    private fun ShownPlan.shoppingOccurrence() = occurrences.single { it.taskId == "task-shopping" }

    @Test
    fun `AC-4 an occurrence pushed to another day keeps its marks`() {
        val plan = shown(Action.PushRestOfToday("a1", MONDAY), from = shoppingCopy)

        val pushed = plan.shoppingOccurrence()
        assertTrue(pushed.date > MONDAY, "the push moved shopping off Monday")
        assertEquals(listOf(listStep.id), pushed.subtasksDone)
    }

    @Test
    fun `AC-4 an occurrence postponed to another day keeps its marks`() {
        val plan = shown(Action.PostponeToAnotherDay("a1", "task-shopping", MONDAY), from = shoppingCopy)

        val postponed = plan.shoppingOccurrence()
        assertTrue(postponed.date > MONDAY, "shopping was postponed off Monday")
        assertEquals(listOf(listStep.id), postponed.subtasksDone)
    }

    @Test
    fun `AC-4 a moved occurrence is ticked by its repeat date`() {
        val moved = laundryOn(MONDAY, SORT).copy(date = WEDNESDAY)

        val plan = shown(tick(HANG, date = MONDAY), from = copyWith(moved, laundryOn(TUESDAY)))

        assertEquals(setOf(SORT.id, HANG.id), plan.laundryMarks(MONDAY))
        assertEquals(emptySet(), plan.laundryMarks(TUESDAY))
    }

    @Test
    fun `AC-4 a tick by the day a moved occurrence now has but not its repeat date is left out`() {
        val moved = laundryOn(MONDAY, SORT).copy(date = WEDNESDAY)

        val plan = shown(tick(HANG, date = WEDNESDAY), from = copyWith(moved))

        assertEquals(setOf(SORT.id), plan.laundryMarks(MONDAY))
    }

    // Ticks that do not apply

    @Test
    fun `AC-9 a tick of a subtask the task does not have is left out and later actions still apply`() {
        val plan =
            shown(
                Action.MarkSubtask("a1", "task-laundry", MONDAY, "sub-unknown", done = true),
                tick(HANG, id = "a2"),
            )

        assertEquals(setOf(SORT.id, HANG.id), plan.laundryMarks())
        assertEquals(listOf(SORT.id, HANG.id).toSet(), plan.laundryOccurrence(MONDAY).subtasksDone.toSet())
    }

    @Test
    fun `AC-9 a tick on a task without subtasks is left out`() {
        val plan = shown(Action.MarkSubtask("a1", "task-shopping", MONDAY, SORT.id, done = true))

        assertEquals(emptyList(), plan.occurrences.single { it.taskId == "task-shopping" }.subtasksDone)
    }

    @Test
    fun `AC-9 a tick on a task deleted before it is left out`() {
        val plan = shown(Action.DeleteTask("a1", "task-laundry"), tick(FILL, id = "a2"))

        assertEquals(emptyList(), plan.subtasks("task-laundry"))
        assertEquals(emptySet(), plan.laundryMarks())
    }

    @Test
    fun `AC-9 a tick on an occurrence that does not exist is left out`() {
        val plan = shown(tick(FILL, date = LocalDate(2026, 12, 10)))

        assertEquals(shown(), plan)
    }

    @Test
    fun `AC-9 a tick on a Done occurrence is left out`() {
        val done = laundryOn(MONDAY, SORT, status = OccurrenceStatus.DONE)

        val plan = shown(tick(FILL), from = copyWith(done))

        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-9 a tick after an unsent Done of the same occurrence is left out`() {
        val plan = shown(Action.MarkDone("a1", "task-laundry", MONDAY), tick(FILL, id = "a2"))

        assertEquals(OccurrenceStatus.DONE, plan.laundryOccurrence(MONDAY).status)
        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-9 a tick on a Skipped occurrence is left out`() {
        val skipped = laundryOn(MONDAY, SORT, status = OccurrenceStatus.SKIPPED)

        val plan = shown(tick(FILL), from = copyWith(skipped))

        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-9 a tick on a waiting task is left out`() {
        val waiting = laundryOn(MONDAY, SORT, status = OccurrenceStatus.WAITING)

        val plan = shown(tick(FILL), from = copyWith(waiting))

        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-9 a subtask of a Missed occurrence within the late-marking limit can be ticked and unticked`() {
        val saturday = LocalDate(2026, 12, 12)
        val missed = laundryOn(saturday, SORT, status = OccurrenceStatus.MISSED)
        val from = copyWith(missed)

        assertEquals(setOf(SORT.id, FILL.id), shown(tick(FILL, date = saturday), from = from).laundryMarks(saturday))
        assertEquals(emptySet(), shown(untick(SORT, date = saturday), from = from).laundryMarks(saturday))
    }

    @Test
    fun `AC-9 a tick on a Missed occurrence older than the late-marking limit is left out`() {
        val lastWednesday = LocalDate(2026, 12, 9)
        val missed = laundryOn(lastWednesday, SORT, status = OccurrenceStatus.MISSED)

        val plan = shown(tick(FILL, date = lastWednesday), from = copyWith(missed))

        assertEquals(setOf(SORT.id), plan.laundryMarks(lastWednesday))
    }

    // AC-2 client side: add and edit carry the list

    @Test
    fun `AC-2 an unsent new task shows its subtasks at once with none ticked`() {
        val list = SubtaskDto("sub-list", "Skriv liste")
        val bake = shopping.copy(id = "task-bake", title = "Bage", subtasks = listOf(list, FILL))

        val plan = shown(Action.AddTask("a1", bake))

        assertEquals(listOf(list, FILL), plan.subtasks("task-bake"))
        assertEquals(emptySet(), plan.subtasksDone("task-bake", MONDAY))
    }

    @Test
    fun `AC-2 an unsent edit shows the new list in its order at once`() {
        val dry = SubtaskDto("sub-dry", "Tørretumbler")

        val plan = shown(Action.EditTask("a1", laundry.copy(subtasks = listOf(FILL, SORT, dry))))

        assertEquals(listOf(FILL, SORT, dry), plan.subtasks("task-laundry"))
    }

    @Test
    fun `AC-2 an unsent edit that renames a subtask keeps its marks`() {
        val renamed = SORT.copy(title = "Sortér hvidt og kulørt")

        val plan = shown(Action.EditTask("a1", laundry.copy(subtasks = listOf(renamed, FILL, HANG))))

        assertEquals(renamed, plan.subtasks("task-laundry").first())
        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-2 an unsent edit that drops a subtask drops its marks on every occurrence`() {
        val from = copyWith(laundryOn(MONDAY, SORT, FILL), laundryOn(TUESDAY, SORT))

        val plan = shown(Action.EditTask("a1", laundry.copy(subtasks = listOf(FILL, HANG))), from = from)

        assertEquals(listOf(FILL.id), plan.laundryOccurrence(MONDAY).subtasksDone)
        assertEquals(emptyList(), plan.laundryOccurrence(TUESDAY).subtasksDone)
    }

    @Test
    fun `AC-2 a subtask dropped and added again under a new id starts unticked`() {
        val again = SORT.copy(id = "sub-sort-2")

        val plan =
            shown(
                Action.EditTask("a1", laundry.copy(subtasks = listOf(FILL, HANG))),
                Action.EditTask("a2", laundry.copy(subtasks = listOf(FILL, HANG, again))),
            )

        assertEquals(emptySet(), plan.laundryMarks())
    }

    @Test
    fun `AC-2 an unsent tick before an edit that drops its subtask is not shown`() {
        val plan = shown(tick(HANG), Action.EditTask("a1", laundry.copy(subtasks = listOf(SORT, FILL))))

        assertEquals(setOf(SORT.id), plan.laundryMarks())
        assertEquals(listOf(SORT.id), plan.laundryOccurrence(MONDAY).subtasksDone)
    }

    @Test
    fun `AC-2 an unsent tick after an edit that drops its subtask is left out`() {
        val plan = shown(Action.EditTask("a1", laundry.copy(subtasks = listOf(SORT, FILL))), tick(HANG, id = "a2"))

        assertEquals(listOf(SORT.id), plan.laundryOccurrence(MONDAY).subtasksDone)
    }

    @Test
    fun `AC-2 an unsent tick of a subtask the edit added applies`() {
        val dry = SubtaskDto("sub-dry", "Tørretumbler")

        val plan =
            shown(
                Action.EditTask("a1", laundry.copy(subtasks = listOf(SORT, FILL, HANG, dry))),
                tick(dry, id = "a2"),
            )

        assertEquals(setOf(SORT.id, dry.id), plan.laundryMarks())
    }

    @Test
    fun `AC-2 an unsent edit of another task leaves the subtasks and marks alone`() {
        val plan = shown(Action.EditTask("a1", shopping.copy(title = "Handle ind")))

        assertEquals(listOf(SORT, FILL, HANG), plan.subtasks("task-laundry"))
        assertEquals(setOf(SORT.id), plan.laundryMarks())
    }

    @Test
    fun `AC-2 an unsent edit with two subtasks under one id is left out`() {
        // The domain refuses it, as the server does (AC-1); a list over 20 cannot be made as a TaskDto.
        val twice = laundry.copy(subtasks = listOf(SORT, SORT.copy(title = "Igen")))

        val plan = shown(Action.EditTask("a1", twice), tick(FILL, id = "a2"))

        assertEquals(listOf(SORT, FILL, HANG), plan.subtasks("task-laundry"))
        assertEquals(setOf(SORT.id, FILL.id), plan.laundryMarks())
    }
}
