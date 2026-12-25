package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.ShownPlan
import app.stow.client.views.Postpone
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-26 the task sheet's state holder (spec 003 AC-37, AC-39; Views "Actions on a task", "Undo"). Tapping a
 * task in Today (list or calendar), in a Week row or on a day opened from the Week view opens one sheet with
 * Done and Postpone (as in the Next view), Edit, Anchor or Unanchor, Make private or Make shared, History and
 * Delete at the bottom. After Done, Skip or Delete the Undo bar shows (AC-39). On the JVM over [FakeQueue]
 * (the real `LocalApply` over a server copy with plan settings).
 *
 * Today is Tuesday 15 December 2026, 15:00 in Copenhagen. The plan, each once today: laundry ("Vasketøj", open
 * for the day, shared), medicine at 20:00 ("Medicin", Anchored) and a diary ("Dagbog", open for the day,
 * Private). Gym ("Træning") was left Planned yesterday (Monday 14 December).
 *
 * API (names chosen here), package `app.stow.ui.task`:
 * - `data class TaskSheet(row: TodayRow, anchored: Boolean, private: Boolean, …)`: the task the sheet is open for;
 *   `anchored` and `private` are the task's in the shown plan when the sheet opened.
 * - `data class TaskSheetState(sheet: TaskSheet? = null, postpone: PostponeSheet? = null,
 *    undo: UndoOffer? = null, problem: NextProblem? = null)`, reusing the Next view's `PostponeSheet`,
 *   `UndoOffer` and `NextProblem`; `sheet` is null while no task sheet is open.
 * - `class TaskSheetFlow(plan: StateFlow<ShownPlan?>, now: () -> Now, enqueue: suspend (Action) -> Action,
 *    cancel: suspend (String) -> Boolean, snoozes: SnoozeKeeper, openEdit: (occurrenceId: String) -> Unit,
 *    openHistory: suspend (taskId: String) -> Unit)` with `val state: StateFlow<TaskSheetState>`,
 *   `fun open(row: TodayRow)`, `fun close()`, `suspend fun done()`, `fun openPostpone()`,
 *   `fun closePostpone()`, `suspend fun later(minutes: Int)`, `suspend fun pickTime(time: LocalTime)`,
 *   `suspend fun anotherDay()`, `suspend fun skip()` (the Postpone sheet follows the `Postponer` rules, as in
 *   Next and Today), `fun edit()`, `suspend fun history()`, `suspend fun undo()`, `fun undoGone()`. Anchor,
 *   Unanchor, Make private, Make shared and Delete go through a question since T-40 (AC-37a): see
 *   [TaskSheetQuestionFlowTest]. The app passes `TaskFormFlow::openEdit` as `openEdit` and
 *   `HistoryFlow::open` as `openHistory`.
 *
 * Readings chosen: Anchor sends `EditTask` with the task as shown and Anchored on; Make private and Make shared
 * send `EditTask` with the task as shown and Private on or off; Unanchor sends `Unanchor`. Edit and History hand
 * over to the edit sheet and the move history, so the task sheet closes. Done, a Postpone choice and Delete
 * close the sheet; only Done, Skip and Delete get the Undo bar. Whether Anchor, Unanchor, Make private and
 * Make shared close the sheet is not pinned here.
 */
class TaskSheetFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val now: Now = at(15, 0)
    private val monday: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)
    private val snoozes = StoredSnoozes(SqlDelightStore(DriverFactory().createDriver()), zone)

    private val laundry = openTask("laundry", "Vasketøj")
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val diary = openTask("diary", "Dagbog").copy(private = true)
    private val gym = openTask("gym", "Træning")

    private lateinit var queue: FakeQueue
    private val edits = mutableListOf<String>()
    private val histories = mutableListOf<String>()

    private fun flow(): TaskSheetFlow {
        val tasks = listOf(laundry, medicine, diary, gym)
        val occurrences =
            listOf(laundry, medicine, diary).map { occurrenceOf(it) } +
                occurrenceOf(gym).copy(repeatDate = monday, date = monday)
        queue = FakeQueue(copyWith(tasks, occurrences)) { now }
        return TaskSheetFlow(
            queue.plan,
            { now },
            queue::enqueue,
            queue::cancel,
            snoozes,
            { occurrenceId -> edits += occurrenceId },
            { taskId -> histories += taskId },
        )
    }

    /** The row a view shows for [task]'s occurrence on [date] (also its repeat date). */
    private fun rowOf(
        task: TaskDto,
        date: LocalDate = TODAY,
    ): TodayRow =
        TodayRow(
            "occ-" + task.id.removePrefix("task-"),
            task.id,
            date,
            date,
            task.time,
            task.title,
            task.energy,
            task.durationMinutes,
            task.note,
            Priority.NORMAL,
            task.anchored,
        )

    private fun TaskSheetFlow.opened(task: TaskDto): TaskSheetFlow {
        open(rowOf(task))
        return this
    }

    /** Asks [question] and says yes to it (AC-37a, T-40). */
    private suspend fun TaskSheetFlow.confirmed(question: SheetQuestion) {
        ask(question)
        confirmQuestion()
    }

    private fun ShownPlan?.task(id: String): TaskDto? = this?.tasks?.firstOrNull { it.id == id }

    private fun ShownPlan?.statusOf(occurrenceId: String): OccurrenceStatus? =
        this?.occurrences?.firstOrNull { it.id == occurrenceId }?.status

    // Opening and closing

    @Test
    fun `AC-37 no task sheet is open until a task is tapped`() {
        val flow = flow()

        assertNull(flow.state.value.sheet)
    }

    @Test
    fun `AC-37 tapping a task opens the sheet for that task`() {
        val flow = flow()

        flow.open(rowOf(laundry))

        val sheet = assertNotNull(flow.state.value.sheet)
        assertEquals("occ-laundry", sheet.row.occurrenceId)
        assertEquals("Vasketøj", sheet.row.title)
    }

    @Test
    fun `AC-37 the sheet knows whether the task is Anchored so it offers Anchor or Unanchor`() {
        val flow = flow()

        flow.open(rowOf(laundry))
        assertEquals(
            false,
            flow.state.value.sheet
                ?.anchored,
        )

        flow.open(rowOf(medicine))
        assertEquals(
            true,
            flow.state.value.sheet
                ?.anchored,
        )
    }

    @Test
    fun `AC-37 the sheet knows whether the task is Private so it offers Make private or Make shared`() {
        val flow = flow()

        flow.open(rowOf(laundry))
        assertEquals(
            false,
            flow.state.value.sheet
                ?.private,
        )

        flow.open(rowOf(diary))
        assertEquals(
            true,
            flow.state.value.sheet
                ?.private,
        )
    }

    @Test
    fun `AC-37 a task no longer in the plan opens no sheet`() {
        val flow = flow()

        flow.open(rowOf(openTask("gone", "Væk")))

        assertNull(flow.state.value.sheet)
    }

    @Test
    fun `AC-37 before the plan is loaded no sheet opens`() {
        val flow =
            TaskSheetFlow(MutableStateFlow<ShownPlan?>(null), { now }, { it }, { false }, snoozes, {}, {})

        flow.open(rowOf(laundry))

        assertNull(flow.state.value.sheet)
    }

    @Test
    fun `AC-37 closing the sheet sends nothing`() {
        val flow = flow().opened(laundry)

        flow.close()

        assertNull(flow.state.value.sheet)
        assertEquals(emptyList(), queue.enqueued)
    }

    // Done and Postpone, as in Next

    @Test
    fun `AC-37 Done marks that time of the task done and closes the sheet`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)

            flow.done()

            assertEquals(listOf<Action>(Action.MarkDone("action-1", laundry.id, TODAY)), queue.enqueued)
            assertEquals(OccurrenceStatus.DONE, queue.plan.value.statusOf("occ-laundry"))
            assertNull(flow.state.value.sheet)
        }

    @Test
    fun `AC-37 Done on a task left from yesterday marks it for its own repeat date`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.open(rowOf(gym, monday))

            flow.done()

            assertEquals(listOf<Action>(Action.MarkDone("action-1", gym.id, monday)), queue.enqueued)
        }

    @Test
    fun `AC-39 Done from the sheet offers Undo`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)

            flow.done()

            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
        }

    @Test
    fun `AC-37 Postpone opens the Next view's Postpone sheet for that task`() {
        val flow = flow().opened(medicine)

        flow.openPostpone()

        val postpone = assertNotNull(flow.state.value.postpone)
        assertEquals("occ-medicine", postpone.row.occurrenceId)
        val shown =
            assertNotNull(
                queue.plan.value
                    ?.occurrences
                    ?.firstOrNull { it.id == "occ-medicine" },
            )
        assertEquals(Postpone.choices(medicine, shown), postpone.choices)
    }

    @Test
    fun `AC-37 closing the Postpone sheet sends nothing`() {
        val flow = flow().opened(laundry)
        flow.openPostpone()

        flow.closePostpone()

        assertNull(flow.state.value.postpone)
        assertEquals(emptyList(), queue.enqueued)
    }

    @Test
    fun `AC-37 Later today on a fixed-time task postpones its reminder as in Next`() =
        runBlocking<Unit> {
            val flow = flow().opened(medicine)
            flow.openPostpone()

            flow.later(30)

            assertEquals(
                listOf<Action>(Action.PostponeReminder("action-1", medicine.id, TODAY, 30)),
                queue.enqueued,
            )
            assertNull(flow.state.value.postpone)
            assertNull(flow.state.value.sheet)
            assertNull(flow.state.value.undo, "only Done, Skip and Delete get Undo")
        }

    @Test
    fun `AC-37 Another day on an Anchored task does nothing as in Next`() =
        runBlocking<Unit> {
            val flow = flow().opened(medicine)
            flow.openPostpone()

            flow.anotherDay()

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-39 Skip from the Postpone sheet skips that time and offers Undo`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)
            flow.openPostpone()

            flow.skip()

            assertEquals(listOf<Action>(Action.MarkSkipped("action-1", laundry.id, TODAY)), queue.enqueued)
            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
            assertNull(flow.state.value.postpone)
            assertNull(flow.state.value.sheet)
        }

    // Edit and History

    @Test
    fun `AC-37 Edit opens the edit sheet for that time of the task and closes the task sheet`() {
        val flow = flow().opened(laundry)

        flow.edit()

        assertEquals(listOf("occ-laundry"), edits)
        assertNull(flow.state.value.sheet)
        assertEquals(emptyList(), queue.enqueued)
    }

    @Test
    fun `AC-37 History opens the move history of the task and closes the task sheet`() =
        runBlocking<Unit> {
            val flow = flow().opened(medicine)

            flow.history()

            assertEquals(listOf(medicine.id), histories)
            assertNull(flow.state.value.sheet)
            assertEquals(emptyList(), queue.enqueued)
        }

    // Anchor or Unanchor

    @Test
    fun `AC-37 Anchor sends EditTask with Anchored on`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)

            flow.confirmed(SheetQuestion.ANCHOR)

            val expected = Action.EditTask("action-1", laundry.copy(anchored = true))
            assertEquals(listOf<Action>(expected), queue.enqueued)
            assertEquals(
                true,
                queue.plan.value
                    .task(laundry.id)
                    ?.anchored,
            )
        }

    @Test
    fun `AC-37 Anchor on a task that is already Anchored sends nothing`() =
        runBlocking<Unit> {
            val flow = flow().opened(medicine)

            flow.confirmed(SheetQuestion.ANCHOR)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-37 Unanchor sends Unanchor for the task`() =
        runBlocking<Unit> {
            val flow = flow().opened(medicine)

            flow.confirmed(SheetQuestion.UNANCHOR)

            assertEquals(listOf<Action>(Action.Unanchor("action-1", medicine.id)), queue.enqueued)
            assertEquals(
                false,
                queue.plan.value
                    .task(medicine.id)
                    ?.anchored,
            )
        }

    @Test
    fun `AC-37 Unanchor on a task that is not Anchored sends nothing`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)

            flow.confirmed(SheetQuestion.UNANCHOR)

            assertEquals(emptyList(), queue.enqueued)
        }

    // Make private or Make shared

    @Test
    fun `AC-37 Make private sends EditTask with Private on`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)

            flow.confirmed(SheetQuestion.MAKE_PRIVATE)

            val expected = Action.EditTask("action-1", laundry.copy(private = true))
            assertEquals(listOf<Action>(expected), queue.enqueued)
            assertEquals(
                true,
                queue.plan.value
                    .task(laundry.id)
                    ?.private,
            )
        }

    @Test
    fun `AC-37 Make shared sends EditTask with Private off`() =
        runBlocking<Unit> {
            val flow = flow().opened(diary)

            flow.confirmed(SheetQuestion.MAKE_SHARED)

            val expected = Action.EditTask("action-1", diary.copy(private = false))
            assertEquals(listOf<Action>(expected), queue.enqueued)
            assertEquals(
                false,
                queue.plan.value
                    .task(diary.id)
                    ?.private,
            )
        }

    @Test
    fun `AC-37 Make private on a task that is already Private sends nothing`() =
        runBlocking<Unit> {
            val flow = flow().opened(diary)

            flow.confirmed(SheetQuestion.MAKE_PRIVATE)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-39 Anchor Unanchor and Make private or shared get no Undo bar`() =
        runBlocking<Unit> {
            val flow = flow()

            flow.open(rowOf(laundry))
            flow.confirmed(SheetQuestion.ANCHOR)
            flow.open(rowOf(medicine))
            flow.confirmed(SheetQuestion.UNANCHOR)
            flow.open(rowOf(diary))
            flow.confirmed(SheetQuestion.MAKE_SHARED)

            assertEquals(3, queue.enqueued.size)
            assertNull(flow.state.value.undo)
        }

    // Delete

    @Test
    fun `AC-37 Delete deletes the task and closes the sheet`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)

            flow.confirmed(SheetQuestion.DELETE)

            assertEquals(listOf<Action>(Action.DeleteTask("action-1", laundry.id)), queue.enqueued)
            assertNull(queue.plan.value.task(laundry.id))
            assertNull(flow.state.value.sheet)
        }

    @Test
    fun `AC-39 Delete offers Undo`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)

            flow.confirmed(SheetQuestion.DELETE)

            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
        }

    // Undo (AC-39)

    @Test
    fun `AC-39 Undo after Delete brings the task back and the bar goes`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)
            flow.confirmed(SheetQuestion.DELETE)

            flow.undo()

            assertEquals(emptyList(), queue.unsentActions)
            assertNotNull(queue.plan.value.task(laundry.id))
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-39 Undo after Done shows the task as not done again`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)
            flow.done()

            flow.undo()

            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(OccurrenceStatus.PLANNED, queue.plan.value.statusOf("occ-laundry"))
        }

    @Test
    fun `AC-39 Undo after Skip shows the task as not skipped again`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)
            flow.openPostpone()
            flow.skip()

            flow.undo()

            assertEquals(emptyList(), queue.unsentActions)
            assertEquals(OccurrenceStatus.PLANNED, queue.plan.value.statusOf("occ-laundry"))
        }

    @Test
    fun `AC-39 Undo after the 5 second hold changes nothing and the bar goes`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)
            flow.confirmed(SheetQuestion.DELETE)
            queue.holdOver = true

            flow.undo()

            assertEquals(listOf<Action>(Action.DeleteTask("action-1", laundry.id)), queue.unsentActions)
            assertNull(queue.plan.value.task(laundry.id))
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-39 when the Undo bar's time is over it goes and the action stays queued`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)
            flow.done()

            flow.undoGone()

            assertNull(flow.state.value.undo)
            assertEquals(listOf<Action>(Action.MarkDone("action-1", laundry.id, TODAY)), queue.unsentActions)
        }

    @Test
    fun `AC-39 Undo with no Undo bar showing takes nothing back`() =
        runBlocking<Unit> {
            val flow = flow().opened(laundry)
            flow.confirmed(SheetQuestion.ANCHOR)

            flow.undo()

            assertEquals(1, queue.unsentActions.size)
            assertTrue(
                queue.plan.value
                    .task(laundry.id)
                    ?.anchored == true,
            )
        }
}
