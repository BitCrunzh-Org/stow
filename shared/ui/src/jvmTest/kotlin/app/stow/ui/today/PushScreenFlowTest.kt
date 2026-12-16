package app.stow.ui.today

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.PushPreviewResponse
import app.stow.client.net.ApiResult
import app.stow.client.store.DriverFactory
import app.stow.client.store.ServerCopy
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.client.views.PreviewSource
import app.stow.client.views.PushFlow
import app.stow.client.views.PushFlowPort
import app.stow.client.views.PushUndo
import app.stow.client.views.StayingTask
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * T-21 push screen state holder (spec 003 AC-28, AC-29) over the real
 * `PushFlow`, a fake [PushFlowPort] and [FakeQueue]. Today is Tuesday
 * 15 December 2026, 15:00 in Copenhagen: laundry and dishes open for the
 * day, the Anchored medicine at 20:00.
 *
 * API (names chosen here), package `app.stow.ui.today`:
 * - `data class PushScreenState(open: Boolean = false, preview: PushScreen? = null,
 *    undoOffered: Boolean = false, message: PushUndo? = null)`; open with no preview yet means it is waiting.
 * - `class PushScreenFlow(push: PushFlow, plan: StateFlow<ShownPlan?>, now: () -> Now)` with
 *   `val state: StateFlow<PushScreenState>`, `suspend fun open()` (shows the screen at once, then the
 *   preview), `fun cancel()`, `suspend fun confirm()`, `suspend fun undo()` (its result in `message`),
 *   `fun refresh()` (on another day the Undo goes) and `fun messageShown()`.
 *
 * Readings chosen: the push's Undo stays the whole day (no 5 s bar); it goes after TakenOut, Sent and
 * TooLate and stays after TryAgain. A push whose confirmed preview moved nothing offers no Undo (there is
 * nothing to bring back, and its Undo could only ever say TryAgain; T-15 carry-over).
 */
class PushScreenFlowTest {
    private var now: Now = at(15, 0)
    private val laundry = openTask("laundry", "Vasketøj")
    private val dishes = openTask("dishes", "Opvask")
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val tomorrow = TODAY.plus(1, DateTimeUnit.DAY)

    private lateinit var queue: FakeQueue
    private val port = Port()

    /** The fake I/O: the push reaches the server once [sent]; [synced] is the plan a sync returns. */
    private inner class Port : PushFlowPort {
        var preview: suspend () -> ApiResult<PushPreviewResponse> = { ApiResult.NetworkError }
        var sent = false
        var synced: ShownPlan? = null

        override suspend fun sendQueue(): Boolean = true

        override suspend fun fetchPreview(): ApiResult<PushPreviewResponse> = preview()

        override suspend fun enqueue(action: Action): Action = queue.enqueue(action)

        override suspend fun takeBack(clientActionId: String): Boolean = !sent && queue.takeBack(clientActionId)

        override suspend fun syncNow(): ShownPlan? = synced
    }

    private fun flowOver(copy: ServerCopy = copyOf(laundry, dishes, medicine)): PushScreenFlow {
        queue = FakeQueue(copy) { now }
        return PushScreenFlow(PushFlow(port), queue.plan) { now }
    }

    private fun pushMove(
        id: Long,
        taskId: String,
    ) = MoveDto(
        id,
        taskId,
        TODAY,
        null,
        MoveTargetDto.Slot(tomorrow, null),
        MoveReasonDto.Push,
        ActorDto.USER,
        Instant.parse("2026-12-15T14:00:00Z"),
    )

    /** The plan after the server applied the push: laundry and dishes moved by moves 60 and 61. */
    private fun planAfterPush(): ShownPlan {
        val moves = listOf(pushMove(60, laundry.id), pushMove(61, dishes.id))
        return LocalApply.shownPlan(copyOf(laundry, dishes, medicine).copy(moves = moves), emptyList(), now)
    }

    private suspend fun PushScreenFlow.confirmed(): PushScreenFlow {
        open()
        confirm()
        return this
    }

    @Test
    fun `AC-28 the screen shows at once and the phone's own preview after 3 seconds without an answer`() =
        runTest {
            val flow = flowOver()
            port.preview = {
                delay(10.seconds)
                ApiResult.NetworkError
            }

            launch { flow.open() }
            runCurrent()
            assertTrue(flow.state.value.open)
            assertNull(flow.state.value.preview, "still waiting")

            advanceUntilIdle()
            val preview = assertNotNull(flow.state.value.preview)
            assertEquals(3000L, currentTime)
            assertEquals(PreviewSource.LOCAL, preview.source)
            assertEquals(2, preview.text.movingCount)
            assertEquals(listOf(StayingTask("Medicin", LocalTime(20, 0))), preview.text.staying)
        }

    @Test
    fun `AC-28 online the screen shows the server's preview`() =
        runTest {
            val flow = flowOver()
            val response =
                PushPreviewResponse(listOf(pushMove(60, laundry.id)), emptyList(), listOf(occurrenceOf(medicine)))
            port.preview = { ApiResult.Ok(response) }

            flow.open()

            val preview = assertNotNull(flow.state.value.preview)
            assertEquals(PreviewSource.SERVER, preview.source)
            assertEquals(1, preview.text.movingCount)
        }

    @Test
    fun `AC-28 Cancel closes the screen and queues nothing`() =
        runTest {
            val flow = flowOver()
            flow.open()

            flow.cancel()

            assertFalse(flow.state.value.open)
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-28 Confirm queues the push for today and the Today list shows the result at once`() =
        runTest {
            val flow = flowOver().confirmed()
            val today = TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes())
            today.refresh()

            assertEquals(Action.PushRestOfToday("action-1", TODAY), queue.enqueued.single())
            assertFalse(flow.state.value.open)
            val shown = assertNotNull(today.state.value.today)
            val left = listOfNotNull(shown.now) + shown.atSetTimes + shown.anyTime
            assertEquals(listOf("Medicin"), left.map { it.title })
        }

    @Test
    fun `AC-29 after a push Undo is offered and before it is sent it takes the push out of the queue`() =
        runTest {
            val flow = flowOver().confirmed()
            assertTrue(flow.state.value.undoOffered)

            flow.undo()

            assertEquals(PushUndo.TakenOut, flow.state.value.message)
            assertEquals(emptyList(), queue.unsentActions)
            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 after the push was sent Undo queues UndoMoves for that push's moves`() =
        runTest {
            val flow = flowOver().confirmed()
            port.sent = true
            port.synced = planAfterPush()

            flow.undo()

            val message = assertIs<PushUndo.Sent>(flow.state.value.message)
            assertEquals(listOf(60L, 61L), message.action.moveIds)
            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 when the push's moves cannot be found yet Undo says try again and stays`() =
        runTest {
            val flow = flowOver().confirmed()
            port.sent = true

            flow.undo()

            assertEquals(PushUndo.TryAgain, flow.state.value.message)
            assertTrue(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 on the next day the Undo goes`() =
        runTest {
            val flow = flowOver().confirmed()
            now = Now(tomorrow, LocalTime(9, 0))

            flow.refresh()

            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 an Undo tapped on the next day says it is too late`() =
        runTest {
            val flow = flowOver().confirmed()
            now = Now(tomorrow, LocalTime(9, 0))

            flow.undo()

            assertEquals(PushUndo.TooLate, flow.state.value.message)
            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 a push whose preview moved nothing offers no Undo`() =
        runTest {
            val flow = flowOver(copyOf(medicine)).confirmed()

            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 the Undo message goes once it has been shown`() =
        runTest {
            val flow = flowOver().confirmed()
            flow.undo()

            flow.messageShown()

            assertNull(flow.state.value.message)
        }

    private fun snoozes(): StoredSnoozes {
        val store = SqlDelightStore(DriverFactory().createDriver())
        return StoredSnoozes(store, TimeZone.of("Europe/Copenhagen"))
    }
}
