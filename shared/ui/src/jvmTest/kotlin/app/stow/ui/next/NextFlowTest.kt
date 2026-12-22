package app.stow.ui.next

import app.stow.api.Action
import app.stow.api.NextDetailsDto
import app.stow.api.RepeatRuleDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.LocalStore
import app.stow.client.store.ServerCopy
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.ShownPlan
import app.stow.client.views.AnotherDayChoice
import app.stow.client.views.PostponeChoices
import app.stow.domain.Now
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.openTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-20 Next view state holder (AC-22, AC-23, AC-24, AC-39), on the JVM with a
 * fake queue whose plan is the real `LocalApply` over a server copy, and the
 * snoozes in a real in-memory store (table `local_snooze`).
 *
 * API (plan 003 `shared/ui` `next`; names chosen by these tests), package `app.stow.ui.next`:
 * - `interface SnoozeKeeper { suspend fun snoozes(plan: ShownPlan): List<LocalSnooze>;
 *    suspend fun keep(snooze: LocalSnooze, plan: ShownPlan) }` (`app.stow.client.views.LocalSnooze`)
 * - `class StoredSnoozes(store: LocalStore, zone: TimeZone) : SnoozeKeeper`: keeps "Later today" on a task
 *   open for the day in the store, keyed by the occurrence's task id and repeat date, `until` as an instant
 *   in [zone]; reads back only snoozes of occurrences in the plan.
 * - `enum class NextProblem { TIME_PASSED }`
 * - `data class PostponeSheet(row: TodayRow, choices: PostponeChoices)`
 * - `data class UndoOffer(clientActionId: String)`
 * - `data class NextState(next: Next? = null, postpone: PostponeSheet? = null, undo: UndoOffer? = null,
 *    problem: NextProblem? = null)`; `next` null means the plan is not loaded yet.
 * - `class NextFlow(plan: StateFlow<ShownPlan?>, now: () -> Now, enqueue: suspend (Action) -> Action,
 *    cancel: suspend (String) -> Boolean, snoozes: SnoozeKeeper)`, wired as
 *   `NextFlow(engine.plan, now, engine::enqueue, engine::cancel, StoredSnoozes(store, zone))`, with
 *   `val state: StateFlow<NextState>`, `suspend fun refresh()`, `suspend fun done()`, `fun openPostpone()`,
 *   `fun closePostpone()`, `suspend fun later(minutes: Int)`, `suspend fun pickTime(time: LocalTime)`,
 *   `suspend fun anotherDay()`, `suspend fun skip()`, `suspend fun undo()`, `fun undoGone()`.
 *   Every action works out the state again itself (no separate `refresh()` needed after it).
 *
 * Readings chosen where the spec is open:
 * - Undo is offered after Done and Skip (also "Skip today"), the held actions of AC-39; Postpone and
 *   Another day are not held, so they get no Undo bar.
 * - The Undo bar goes after 5 seconds: the screen calls `undoGone()`; the queue's hold decides whether a late
 *   tap still cancels (it does not when the hold has passed).
 * - A picked time that is not after now is refused with `TIME_PASSED`; nothing is sent (PR 110 review).
 * - Choices not offered for a task (picked time and Another day for an Anchored task) send nothing.
 */
class NextFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private var now: Now = at(15, 0)
    private val store: LocalStore = SqlDelightStore(DriverFactory().createDriver())

    private val dentist = fixedTask("dentist", "Tandlæge", LocalTime(15, 20))
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(15, 10), anchored = true)
    private val laundry = openTask("laundry", "Vasketøj")
    private val dishes = openTask("dishes", "Opvask", priority = Priority.HIGH)
    private val teeth = openTask("teeth", "Børst tænder", repeat = RepeatRuleDto.Daily)

    private val doneCountOn = NextDetailsDto(doneCount = true)

    private lateinit var queue: FakeQueue

    private fun flowOver(copy: ServerCopy): NextFlow {
        queue = FakeQueue(copy) { now }
        return newFlow()
    }

    private fun newFlow(): NextFlow {
        val snoozes = StoredSnoozes(store, zone)
        return NextFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes)
    }

    private fun NextFlow.shownTitle(): String? =
        state.value.next
            ?.task
            ?.title

    // AC-22 which task Next shows

    @Test
    fun `AC-22 shows the fixed-time task due within 30 minutes before a task open for the day`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist, dishes))
            flow.refresh()

            assertEquals("Tandlæge", flow.shownTitle())
        }

    @Test
    fun `AC-22 before the plan is loaded nothing is shown and it does not say nothing more today`() =
        runBlocking {
            val noPlan = MutableStateFlow<ShownPlan?>(null)
            val flow = NextFlow(noPlan, { now }, { it }, { false }, StoredSnoozes(store, zone))
            flow.refresh()

            assertNull(flow.state.value.next)
        }

    // AC-23 Done and nothing left

    @Test
    fun `AC-23 Done queues MarkDone for the shown task and its repeat date`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes))
            flow.refresh()
            flow.done()

            assertEquals(listOf<Action>(Action.MarkDone("action-1", dishes.id, TODAY)), queue.enqueued)
        }

    @Test
    fun `AC-23 after Done the next task slides in`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes, laundry))
            flow.refresh()
            assertEquals("Opvask", flow.shownTitle())

            flow.done()

            assertEquals("Vasketøj", flow.shownTitle())
        }

    @Test
    fun `AC-23 after the last task is done it says nothing more today with the done count`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes, details = doneCountOn))
            flow.refresh()
            flow.done()

            val next = assertNotNull(flow.state.value.next)
            assertNull(next.task)
            assertEquals(1, next.doneCount)
        }

    @Test
    fun `AC-23 Done with nothing left today sends nothing`() =
        runBlocking {
            val flow = flowOver(copyOf())
            flow.refresh()
            flow.done()

            assertTrue(queue.enqueued.isEmpty())
            assertNull(flow.state.value.undo)
        }

    // AC-39 Undo

    @Test
    fun `AC-39 after Done an Undo bar is offered for the queued action`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes))
            flow.refresh()
            flow.done()

            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
        }

    @Test
    fun `AC-39 Undo takes the Done back out of the queue and the task comes back`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes, laundry))
            flow.refresh()
            flow.done()
            flow.undo()

            assertTrue(queue.unsentActions.isEmpty())
            assertEquals("Opvask", flow.shownTitle())
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-39 Undo after the 5 second hold changes nothing and the bar goes`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes, laundry))
            flow.refresh()
            flow.done()
            queue.holdOver = true
            flow.undo()

            assertEquals(1, queue.unsentActions.size)
            assertEquals("Vasketøj", flow.shownTitle())
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-39 when the Undo bar's 5 seconds are over it goes and the Done stays queued`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes))
            flow.refresh()
            flow.done()
            flow.undoGone()

            assertNull(flow.state.value.undo)
            assertEquals(1, queue.unsentActions.size)
        }

    @Test
    fun `AC-39 Skip from the Postpone sheet offers Undo`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes))
            flow.refresh()
            flow.openPostpone()
            flow.skip()

            assertEquals(listOf<Action>(Action.MarkSkipped("action-1", dishes.id, TODAY)), queue.enqueued)
            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
            assertNull(flow.state.value.postpone)
        }

    // AC-24 Postpone

    @Test
    fun `AC-24 Postpone on a fixed-time task offers 15, 30 and 60 minutes, a picked time and Another day`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist))
            flow.refresh()
            flow.openPostpone()

            val sheet = assertNotNull(flow.state.value.postpone)
            assertEquals("Tandlæge", sheet.row.title)
            assertEquals(PostponeChoices(listOf(15, 30, 60), true, AnotherDayChoice.ANOTHER_DAY), sheet.choices)
        }

    @Test
    fun `AC-24 for a task that repeats every day Another day reads Skip today and skips with Undo`() =
        runBlocking {
            val flow = flowOver(copyOf(teeth))
            flow.refresh()
            flow.openPostpone()
            assertEquals(
                AnotherDayChoice.SKIP_TODAY,
                flow.state.value.postpone
                    ?.choices
                    ?.anotherDay,
            )

            flow.anotherDay()

            assertEquals(listOf<Action>(Action.MarkSkipped("action-1", teeth.id, TODAY)), queue.enqueued)
            assertEquals(UndoOffer("action-1"), flow.state.value.undo)
        }

    @Test
    fun `AC-24 Another day sends PostponeToAnotherDay without an Undo bar`() =
        runBlocking {
            val flow = flowOver(copyOf(laundry))
            flow.refresh()
            flow.openPostpone()
            flow.anotherDay()

            assertEquals(listOf<Action>(Action.PostponeToAnotherDay("action-1", laundry.id, TODAY)), queue.enqueued)
            assertNull(flow.state.value.undo)
            assertNull(flow.state.value.postpone)
        }

    @Test
    fun `AC-24 30 minutes later on a fixed-time task sends PostponeReminder and closes the sheet`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist))
            flow.refresh()
            flow.openPostpone()
            flow.later(30)

            assertEquals(listOf<Action>(Action.PostponeReminder("action-1", dentist.id, TODAY, 30)), queue.enqueued)
            assertNull(flow.state.value.postpone)
            assertNull(flow.state.value.undo)
        }

    @Test
    fun `AC-24 a picked later time moves a fixed-time task to today at that time`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist))
            flow.refresh()
            flow.openPostpone()
            flow.pickTime(LocalTime(18, 0))

            val expected = Action.MoveByHand("action-1", dentist.id, TODAY, TODAY, LocalTime(18, 0))
            assertEquals(listOf<Action>(expected), queue.enqueued)
            assertNull(flow.state.value.postpone)
        }

    @Test
    fun `AC-24 a picked time that has already passed is refused and nothing is sent`() =
        runBlocking<Unit> {
            val flow = flowOver(copyOf(dentist))
            flow.refresh()
            flow.openPostpone()
            flow.pickTime(LocalTime(14, 30))
            flow.pickTime(LocalTime(15, 0))

            assertTrue(queue.enqueued.isEmpty())
            assertEquals(NextProblem.TIME_PASSED, flow.state.value.problem)
            assertNotNull(flow.state.value.postpone)
        }

    @Test
    fun `AC-24 an Anchored task is never moved to a picked time or another day`() =
        runBlocking {
            val flow = flowOver(copyOf(medicine))
            flow.refresh()
            flow.openPostpone()
            flow.pickTime(LocalTime(18, 0))
            flow.anotherDay()

            assertTrue(queue.enqueued.isEmpty())
            assertEquals("Medicin", flow.shownTitle())
        }

    @Test
    fun `AC-24 closing the Postpone sheet sends nothing`() =
        runBlocking {
            val flow = flowOver(copyOf(dentist))
            flow.refresh()
            flow.openPostpone()
            flow.closePostpone()

            assertNull(flow.state.value.postpone)
            assertTrue(queue.enqueued.isEmpty())
        }

    @Test
    fun `AC-24 Later today on a task open for the day keeps it out of Next on this phone until then`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes, laundry))
            flow.refresh()
            flow.openPostpone()
            flow.later(15)

            assertTrue(queue.enqueued.isEmpty())
            assertEquals("Vasketøj", flow.shownTitle())

            now = at(15, 15)
            flow.refresh()
            assertEquals("Opvask", flow.shownTitle())
        }

    @Test
    fun `AC-24 a snooze is kept in the phone's store and lasts across an app restart`() =
        runBlocking {
            val flow = flowOver(copyOf(dishes, laundry))
            flow.refresh()
            flow.openPostpone()
            flow.later(60)

            val restarted = newFlow()
            restarted.refresh()

            assertEquals("Vasketøj", restarted.shownTitle())
            assertEquals(listOf(dishes.id to TODAY), store.snoozes().map { it.taskId to it.repeatDate })
        }

    @Test
    fun `AC-24 a snooze that has ended is pruned from the phone's store when Next looks again`() =
        runBlocking<Unit> {
            val flow = flowOver(copyOf(dishes, laundry))
            flow.refresh()
            flow.openPostpone()
            flow.later(15)

            now = at(15, 30)
            flow.refresh()

            assertEquals(emptyList(), store.snoozes())
            assertEquals("Opvask", flow.shownTitle())
        }
}
