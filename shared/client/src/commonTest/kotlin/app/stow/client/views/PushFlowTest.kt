package app.stow.client.views

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.PushPreviewResponse
import app.stow.api.TaskDto
import app.stow.client.net.ApiResult
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.WeekFixtures.move
import app.stow.client.views.WeekFixtures.slot
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * T-15 push flow (spec 003 AC-28 preview and confirm, AC-29 same-day undo;
 * Tasks "Push the rest of the day" steps 1 to 5).
 *
 * Intended API (names chosen here), in `views/PushFlow.kt`:
 * - `PUSH_PREVIEW_TIMEOUT: Duration = 3.seconds`.
 * - `interface PushFlowPort`, the I/O seams (the app wires them to
 *   `SyncEngine`, `ActionQueue` and `StowApi`):
 *   - `suspend fun sendQueue(): Boolean` sends the queue now; false when it
 *     could not (offline, 401).
 *   - `suspend fun fetchPreview(): ApiResult<PushPreviewResponse>` is
 *     `GET /api/push-preview`.
 *   - `suspend fun enqueue(action: Action): Action` queues a local change and
 *     returns it as stored, with its client action id.
 *   - `suspend fun takeBack(clientActionId: String): Boolean` takes the action
 *     out of the queue if it has not been sent yet; false once it has.
 *   - `suspend fun syncNow(): ShownPlan?` sends and pulls, and returns the
 *     shown plan after the pull.
 * - `enum class PreviewSource { SERVER, LOCAL }`,
 *   `data class PushScreen(val text: PushPreviewText, val source: PreviewSource)`.
 * - `sealed interface PushUndo`: `TakenOut` (the push left the queue),
 *   `Sent(val action: Action.UndoMoves)` (the queued undo), `TooLate` (another
 *   day), `NothingToUndo` (no push made today, or it was already undone),
 *   `TryAgain` (the push was sent but its moves could not be found yet: offline,
 *   the sync failed, or the plan does not have them; the push is kept and Undo
 *   stays).
 * - `class PushFlow(port: PushFlowPort, timeout: Duration = PUSH_PREVIEW_TIMEOUT)`:
 *   - `suspend fun preview(plan: ShownPlan, now: Now): PushScreen`: sends the
 *     queue, then shows the server's preview; the local one
 *     (`PushPreviews.local(plan, now)`) when sending fails, the server answers
 *     with anything but Ok, or sending and fetching together take longer than
 *     the timeout. Showing the screen queues nothing (Cancel just closes it).
 *   - `suspend fun confirm(plan: ShownPlan, now: Now): Action` queues
 *     `PushRestOfToday(now.date)` and remembers it for Undo.
 *   - `fun canUndo(today: LocalDate): Boolean`: a push is remembered and it is
 *     still its day.
 *   - `suspend fun undo(plan: ShownPlan, today: LocalDate): PushUndo`. The
 *     push's moves are the moves with reason Push from the push's day whose id
 *     is higher than every move id in the plan given to [PushFlow.confirm]
 *     (the server numbers moves in order, and phone and server clocks may
 *     differ). When [plan] has none yet, the flow syncs once and looks again.
 */
class PushFlowTest {
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dishes = openTask("dishes", title = "Opvask")
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val tomorrow = TODAY.plus(1, DateTimeUnit.DAY)
    private val plan = shownToday(laundry, dishes, medicine)

    /** What the server would say: only laundry moves (the phone would say two). */
    private val serverPreview =
        PushPreviewResponse(
            moves = listOf(pushMove(50, laundry)),
            occurrences = listOf(occurrenceOf(laundry, date = tomorrow)),
            staying = listOf(occurrenceOf(medicine)),
        )

    // Preview (AC-28)

    @Test
    fun `AC-28 online the push screen sends the queue first and then shows the server preview`() =
        runTest {
            val port = FakePushPort(preview = { ApiResult.Ok(serverPreview) })

            val screen = PushFlow(port).preview(plan, afternoon)

            assertEquals(PreviewSource.SERVER, screen.source)
            assertEquals(PushPreviews.fromServer(serverPreview, plan), screen.text)
            assertEquals(listOf("send", "fetch"), port.events)
        }

    @Test
    fun `AC-28 shows the server preview when it answers within 3 seconds`() =
        runTest {
            val port =
                FakePushPort(preview = {
                    delay(2900.milliseconds)
                    ApiResult.Ok(serverPreview)
                })

            val screen = PushFlow(port).preview(plan, afternoon)

            assertEquals(PreviewSource.SERVER, screen.source)
        }

    @Test
    fun `AC-28 shows the local preview after 3 seconds when the server does not answer`() =
        runTest {
            val port =
                FakePushPort(preview = {
                    delay(10.seconds)
                    ApiResult.Ok(serverPreview)
                })

            val screen = PushFlow(port).preview(plan, afternoon)

            assertLocal(screen)
            assertEquals(3000L, currentTime)
        }

    @Test
    fun `AC-28 shows the local preview after 3 seconds when sending the queue hangs`() =
        runTest {
            val port = FakePushPort(sendTakes = 60.seconds, preview = { ApiResult.Ok(serverPreview) })

            val screen = PushFlow(port).preview(plan, afternoon)

            assertLocal(screen)
            assertEquals(3000L, currentTime)
        }

    @Test
    fun `AC-28 counts the 3 seconds from the tap including sending the queue`() =
        runTest {
            val port =
                FakePushPort(sendTakes = 2.seconds, preview = {
                    delay(2.seconds)
                    ApiResult.Ok(serverPreview)
                })

            val screen = PushFlow(port).preview(plan, afternoon)

            assertLocal(screen)
            assertEquals(3000L, currentTime)
        }

    @Test
    fun `AC-28 offline shows the local preview at once without asking the server`() =
        runTest {
            val port = FakePushPort(sendWorks = false, preview = { ApiResult.Ok(serverPreview) })

            val screen = PushFlow(port).preview(plan, afternoon)

            assertLocal(screen)
            assertEquals(0L, currentTime)
            assertFalse("fetch" in port.events)
        }

    @Test
    fun `AC-28 shows the local preview when the push preview call gets no answer`() =
        runTest {
            val screen = PushFlow(FakePushPort(preview = { ApiResult.NetworkError })).preview(plan, afternoon)

            assertLocal(screen)
        }

    @Test
    fun `AC-28 shows the local preview when the server fails or refuses the push preview`() =
        runTest {
            listOf(ApiResult.ServerError, ApiResult.Unauthorized, ApiResult.Rejected("error")).forEach { answer ->
                val screen = PushFlow(FakePushPort(preview = { answer })).preview(plan, afternoon)

                assertLocal(screen)
            }
        }

    @Test
    fun `AC-28 the local preview never moves an Anchored task`() =
        runTest {
            val screen = PushFlow(FakePushPort(sendWorks = false)).preview(plan, afternoon)

            assertEquals(PushPreviewText(2, listOf(StayingTask("Medicin", LocalTime(20, 0)))), screen.text)
        }

    @Test
    fun `AC-28 showing the push screen and cancelling queues nothing`() =
        runTest {
            val port = FakePushPort(preview = { ApiResult.Ok(serverPreview) })

            PushFlow(port).preview(plan, afternoon)

            assertEquals(emptyList(), port.queue)
        }

    // Confirm (AC-28)

    @Test
    fun `AC-28 confirm queues PushRestOfToday for today`() =
        runTest {
            val port = FakePushPort()

            val queued = PushFlow(port).confirm(plan, afternoon)

            val push = assertIs<Action.PushRestOfToday>(queued)
            assertEquals(TODAY, push.date)
            assertEquals(listOf<Action>(push), port.queue)
        }

    // Undo (AC-29)

    @Test
    fun `AC-29 offers Undo after a push for the rest of that day only`() =
        runTest {
            val flow = PushFlow(FakePushPort())
            assertFalse(flow.canUndo(TODAY))

            flow.confirm(plan, afternoon)

            assertTrue(flow.canUndo(TODAY))
            assertFalse(flow.canUndo(tomorrow))
        }

    @Test
    fun `AC-29 undo takes a push that has not been sent yet out of the queue`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            flow.confirm(plan, afternoon)

            val undo = flow.undo(plan, TODAY)

            assertEquals(PushUndo.TakenOut, undo)
            assertEquals(emptyList(), port.queue)
        }

    @Test
    fun `AC-29 undo of a sent push sends UndoMoves with the ids of the moves of that push only`() =
        runTest {
            val earlierPush = pushMove(30, dishes)
            val before = plan.copy(moves = listOf(earlierPush))
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(before, afternoon)
            port.sent(push)
            val after =
                before.copy(
                    moves =
                        listOf(
                            earlierPush,
                            pushMove(41, laundry),
                            pushMove(42, dishes),
                            move(43, laundry, from = tomorrow, to = slot(tomorrow.plus(1, DateTimeUnit.DAY))),
                        ),
                )

            val undo = flow.undo(after, TODAY)

            val sent = assertIs<PushUndo.Sent>(undo)
            assertEquals(listOf(41L, 42L), sent.action.moveIds.sorted())
            assertEquals(listOf(push, sent.action), port.queue)
        }

    @Test
    fun `AC-29 undo of a sent push not yet pulled syncs and then sends UndoMoves`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(plan, afternoon)
            port.sent(push)
            port.planAfterSync = plan.copy(moves = listOf(pushMove(41, laundry), pushMove(42, dishes)))

            val undo = flow.undo(plan, TODAY)

            val sent = assertIs<PushUndo.Sent>(undo)
            assertEquals(listOf(41L, 42L), sent.action.moveIds.sorted())
        }

    @Test
    fun `AC-29 undo of a sent push whose moves the synced plan does not have yet asks to try again`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(plan, afternoon)
            port.sent(push)
            port.planAfterSync = plan

            val undo = flow.undo(plan, TODAY)

            assertEquals(PushUndo.TryAgain, undo)
            assertTrue(flow.canUndo(TODAY))
            assertEquals(listOf(push), port.queue)
        }

    @Test
    fun `AC-29 undo of a sent push while offline asks to try again and keeps Undo`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(plan, afternoon)
            port.sent(push)
            port.planAfterSync = null

            val undo = flow.undo(plan, TODAY)

            assertEquals(PushUndo.TryAgain, undo)
            assertTrue(flow.canUndo(TODAY))
            assertEquals(listOf(push), port.queue)
        }

    @Test
    fun `AC-29 undo retried after an offline attempt sends UndoMoves for the moves of the push`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(plan, afternoon)
            port.sent(push)
            port.planAfterSync = null
            flow.undo(plan, TODAY)
            port.planAfterSync = plan.copy(moves = listOf(pushMove(41, laundry), pushMove(42, dishes)))

            val retry = flow.undo(plan, TODAY)

            val sent = assertIs<PushUndo.Sent>(retry)
            assertEquals(listOf(41L, 42L), sent.action.moveIds.sorted())
            assertEquals(listOf(push, sent.action), port.queue)
            assertFalse(flow.canUndo(TODAY))
        }

    @Test
    fun `AC-29 undo of a sent push asks to try again when the sync fails`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(plan, afternoon)
            port.sent(push)
            port.syncFailure = IllegalStateException("sync failed")

            val undo = flow.undo(plan, TODAY)

            assertEquals(PushUndo.TryAgain, undo)
            assertTrue(flow.canUndo(TODAY))
            assertEquals(listOf(push), port.queue)
        }

    @Test
    fun `AC-29 undo on the next day does nothing`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(plan, afternoon)

            val undo = flow.undo(plan, tomorrow)

            assertEquals(PushUndo.TooLate, undo)
            assertEquals(listOf(push), port.queue)
        }

    @Test
    fun `AC-29 one Undo undoes the push once and then Undo is gone`() =
        runTest {
            val port = FakePushPort()
            val flow = PushFlow(port)
            val push = flow.confirm(plan, afternoon)
            port.sent(push)
            val after = plan.copy(moves = listOf(pushMove(41, laundry)))
            flow.undo(after, TODAY)

            val again = flow.undo(after, TODAY)

            assertEquals(PushUndo.NothingToUndo, again)
            assertFalse(flow.canUndo(TODAY))
            assertEquals(1, port.queue.count { it is Action.UndoMoves })
        }

    @Test
    fun `AC-29 undo before any push does nothing`() =
        runTest {
            val port = FakePushPort()

            assertEquals(PushUndo.NothingToUndo, PushFlow(port).undo(plan, TODAY))
            assertEquals(emptyList(), port.queue)
        }

    private fun assertLocal(screen: PushScreen) {
        assertEquals(PreviewSource.LOCAL, screen.source)
        assertEquals(PushPreviews.local(plan, afternoon), screen.text)
    }

    private fun pushMove(
        id: Long,
        task: TaskDto,
    ): MoveDto = move(id, task, from = TODAY, to = slot(tomorrow), reason = MoveReasonDto.Push, actor = ActorDto.USER)
}

/**
 * The push flow's I/O on virtual time: sending the queue takes [sendTakes] and
 * works when [sendWorks]; the push preview answers with [preview]. [queue]
 * holds the queued actions with ids `action-1`, `action-2`, …; an action
 * marked [sent] can no longer be taken back. [events] lists "send" and
 * "fetch" in the order they happened. [syncNow] returns [planAfterSync], or
 * throws [syncFailure] when one is set.
 */
private class FakePushPort(
    private val sendWorks: Boolean = true,
    private val sendTakes: Duration = Duration.ZERO,
    private val preview: suspend () -> ApiResult<PushPreviewResponse> = { ApiResult.NetworkError },
) : PushFlowPort {
    val events = mutableListOf<String>()
    val queue = mutableListOf<Action>()
    var planAfterSync: ShownPlan? = null
    var syncFailure: Throwable? = null
    private val sentIds = mutableSetOf<String>()
    private var nextId = 1

    fun sent(action: Action) {
        sentIds += action.clientActionId
    }

    override suspend fun sendQueue(): Boolean {
        events += "send"
        delay(sendTakes)
        return sendWorks
    }

    override suspend fun fetchPreview(): ApiResult<PushPreviewResponse> {
        events += "fetch"
        return preview()
    }

    override suspend fun enqueue(action: Action): Action {
        val stored =
            when (action) {
                is Action.PushRestOfToday -> action.copy(clientActionId = "action-${nextId++}")
                is Action.UndoMoves -> action.copy(clientActionId = "action-${nextId++}")
                else -> error("The push flow queues only pushes and undos")
            }
        queue += stored
        return stored
    }

    override suspend fun takeBack(clientActionId: String): Boolean {
        if (clientActionId in sentIds) return false
        return queue.removeAll { it.clientActionId == clientActionId }
    }

    override suspend fun syncNow(): ShownPlan? {
        syncFailure?.let { throw it }
        return planAfterSync
    }
}
