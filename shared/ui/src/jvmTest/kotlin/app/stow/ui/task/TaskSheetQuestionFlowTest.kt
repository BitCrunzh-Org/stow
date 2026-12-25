package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.ServerCopy
import app.stow.client.store.SqlDelightStore
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.task.SubtaskFixtures.FILL
import app.stow.ui.task.SubtaskFixtures.HANG
import app.stow.ui.task.SubtaskFixtures.LAUNDRY
import app.stow.ui.task.SubtaskFixtures.SORT
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 003 T-40 the question before Delete, Anchor, Unanchor, Make private and Make shared in the task sheet's state
 * holder (AC-37a, with AC-37 and AC-39). What each sends once it is confirmed, and its Undo, is in
 * [TaskSheetFlowTest]; how it looks is in [TaskSheetQuestionsScreenTest].
 *
 * API, package `app.stow.ui.task`:
 * - `enum class SheetQuestion { DELETE, ANCHOR, UNANCHOR, MAKE_PRIVATE, MAKE_SHARED }`.
 * - `TaskSheetState` gains `question: SheetQuestion? = null`, set only while a sheet is open.
 * - `TaskSheet` gains, after `addedBy`, `repeats: Boolean = false` (the task has a repeat rule) and
 *   `taskTitle: String = row.title` (the title of the whole task, which [TaskSheet.row] may have changed for this one
 *   time).
 * - `TaskSheetFlow` has `fun ask(question: SheetQuestion)`, `suspend fun confirmQuestion()` and `fun closeQuestion()`
 *   in place of `anchor`, `unanchor`, `makePrivate`, `makeShared` and `delete`.
 *
 * Readings:
 * - A question is about the open sheet: it closes with it, and does not go on to the next sheet that opens.
 * - One question at a time: "Er hele opgaven færdig?" (spec 006 AC-11) gives way to the one asked.
 * - A confirmed question always closes, also when there was nothing to send. Whether the sheet then stays is not
 *   pinned here.
 */
class TaskSheetQuestionFlowTest {
    private val now: Now = at(15, 0)
    private val snoozes =
        StoredSnoozes(SqlDelightStore(DriverFactory().createDriver()), TimeZone.of("Europe/Copenhagen"))
    private val diary = openTask("diary", "Dagbog")
    private val walk = openTask("walk", "Gåtur", repeat = RepeatRuleDto.Daily)
    private lateinit var queue: FakeQueue

    private fun flow(
        laundry: TaskDto = LAUNDRY,
        opened: String = "occ-laundry",
    ): TaskSheetFlow {
        val walkWithBo = occurrenceOf(walk).copy(overrides = OccurrenceOverridesDto(title = "Gåtur med Bo"))
        val occurrences = listOf(occurrenceOf(laundry), occurrenceOf(diary), walkWithBo)
        queue = FakeQueue(copyWith(listOf(laundry, diary, walk), occurrences)) { now }
        val flow = TaskSheetFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes, {}, {})
        assertTrue(flow.openOccurrence(opened))
        return flow
    }

    private fun ServerCopy.withLaundry(change: (TaskDto) -> TaskDto) =
        copy(tasks = tasks.map { if (it.id == LAUNDRY.id) change(it) else it })

    private fun ServerCopy.withoutLaundry() =
        copy(
            tasks = tasks.filter { it.id != LAUNDRY.id },
            occurrences = occurrences.filter { it.taskId != LAUNDRY.id },
        )

    // ---- Asking and going back ----------------------------------------------------

    @Test
    fun `AC-37a a question opens over the sheet and sends nothing`() =
        SheetQuestion.entries.forEach { question ->
            val flow = flow()
            assertNull(flow.state.value.question)

            flow.ask(question)

            assertEquals(question, flow.state.value.question)
            assertNotNull(flow.state.value.sheet)
            assertEquals(emptyList(), queue.enqueued, "$question")
        }

    @Test
    fun `AC-37a the way back leads to the open sheet and a later yes sends nothing`() =
        runBlocking<Unit> {
            SheetQuestion.entries.forEach { question ->
                val flow = flow()
                flow.ask(question)

                flow.closeQuestion()
                assertNull(flow.state.value.question)
                assertNotNull(flow.state.value.sheet)

                flow.confirmQuestion()
                assertEquals(emptyList(), queue.enqueued, "$question")
                assertNull(flow.state.value.undo)
            }
        }

    @Test
    fun `AC-37a without an open sheet nothing is asked or sent`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.close()

            flow.ask(SheetQuestion.DELETE)
            assertNull(flow.state.value.question)

            flow.confirmQuestion()
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-37a a second yes sends nothing more`() =
        runBlocking<Unit> {
            listOf(SheetQuestion.DELETE, SheetQuestion.ANCHOR, SheetQuestion.MAKE_PRIVATE).forEach { question ->
                val flow = flow()
                flow.ask(question)

                flow.confirmQuestion()
                assertNull(flow.state.value.question)
                flow.confirmQuestion()

                assertEquals(1, queue.enqueued.size, "$question")
            }
        }

    @Test
    fun `AC-37a a question closes with the sheet and does not go on to the next one`() =
        runBlocking<Unit> {
            val flow = flow()

            flow.ask(SheetQuestion.DELETE)
            flow.openOccurrence("occ-diary")
            assertNull(flow.state.value.question, "a question about laundry is asked about the diary")

            flow.ask(SheetQuestion.DELETE)
            flow.close()
            assertNull(flow.state.value.question)
            flow.openOccurrence("occ-diary")
            assertNull(flow.state.value.question, "the question came back")

            flow.confirmQuestion()
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-37a one question at a time`() =
        runBlocking<Unit> {
            val flow = flow()
            listOf(SORT, FILL, HANG).forEach { flow.tickSubtask(it.id) }
            assertTrue(flow.state.value.askDone)

            flow.ask(SheetQuestion.DELETE)

            assertFalse(flow.state.value.askDone)
            assertEquals(SheetQuestion.DELETE, flow.state.value.question)
        }

    // ---- What the question says ---------------------------------------------------

    @Test
    fun `AC-37a the sheet knows whether the task repeats and what the whole task is called`() {
        val once = assertNotNull(flow().state.value.sheet)
        assertEquals(false to "Vasketøj", once.repeats to once.taskTitle)

        val daily = assertNotNull(flow(opened = "occ-walk").state.value.sheet)
        assertEquals("Gåtur med Bo", daily.row.title)
        assertEquals(true to "Gåtur", daily.repeats to daily.taskTitle)
    }

    // ---- The task goes or changes while the question is open ----------------------

    @Test
    fun `AC-37a a question closes when its task is gone`() =
        runBlocking<Unit> {
            SheetQuestion.entries.forEach { question ->
                val flow = flow()
                flow.ask(question)

                queue.arrive { it.withoutLaundry() }
                flow.refresh()

                assertNull(flow.state.value.question, "$question")
                flow.confirmQuestion()
                assertEquals(emptyList(), queue.enqueued, "$question")
            }
        }

    @Test
    fun `AC-37a AC-39 a yes about a task that has just gone sends nothing and offers no Undo`() =
        runBlocking<Unit> {
            SheetQuestion.entries.forEach { question ->
                val flow = flow()
                flow.ask(question)
                queue.arrive { it.withoutLaundry() }

                flow.confirmQuestion()

                assertEquals(emptyList(), queue.enqueued, "$question")
                assertNull(flow.state.value.question, "$question")
                assertNull(flow.state.value.undo, "$question")
            }
        }

    @Test
    fun `AC-37a a question stays open when the plan changes and its task is still there`() {
        val flow = flow()
        flow.ask(SheetQuestion.DELETE)

        queue.arrive { copy -> copy.withLaundry { it.copy(energy = 3) } }
        flow.refresh()

        assertEquals(SheetQuestion.DELETE, flow.state.value.question)
    }

    @Test
    fun `AC-37a a yes to what has already been done elsewhere sends nothing and closes the question`() =
        runBlocking<Unit> {
            val anchored = LAUNDRY.copy(anchored = true)
            val private = LAUNDRY.copy(private = true)
            listOf(
                Triple(SheetQuestion.ANCHOR, LAUNDRY, anchored),
                Triple(SheetQuestion.UNANCHOR, anchored, LAUNDRY),
                Triple(SheetQuestion.MAKE_PRIVATE, LAUNDRY, private),
                Triple(SheetQuestion.MAKE_SHARED, private, LAUNDRY),
            ).forEach { (question, before, after) ->
                val flow = flow(before)
                flow.ask(question)
                queue.arrive { copy -> copy.withLaundry { after } }
                flow.refresh()

                flow.confirmQuestion()

                assertEquals(emptyList(), queue.enqueued, "$question")
                assertNull(flow.state.value.question, "$question")
            }
        }

    @Test
    fun `AC-37a a yes keeps what was changed elsewhere while the question was open`() =
        runBlocking<Unit> {
            val changed = LAUNDRY.copy(title = "Vaske sengetøj", energy = 3)
            listOf(
                SheetQuestion.ANCHOR to changed.copy(anchored = true),
                SheetQuestion.MAKE_PRIVATE to changed.copy(private = true),
            ).forEach { (question, expected) ->
                val flow = flow()
                flow.ask(question)
                queue.arrive { copy -> copy.withLaundry { changed } }

                flow.confirmQuestion()

                assertEquals(listOf<Action>(Action.EditTask("action-1", expected)), queue.enqueued)
            }
        }
}
