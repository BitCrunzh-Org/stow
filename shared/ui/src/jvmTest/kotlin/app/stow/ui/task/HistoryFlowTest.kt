package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.MovesResponse
import app.stow.api.TaskDto
import app.stow.client.net.ApiResult
import app.stow.client.store.ServerCopy
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * T-24 a task's move history (spec 003 AC-38): online it reads `GET /api/tasks/{id}/moves`
 * (`StowApi.taskMoves`); offline it shows the moves in the local copy. Each move has Undo (`UndoMoves`).
 * On the JVM over [FakeQueue] (the real `LocalApply` over a server copy) and a scripted `loadMoves`. Today is
 * Tuesday 15 December 2026, 15:00. The rows come from `Moves.history` (T-13, tested in `shared/client`).
 *
 * The plan: laundry ("Vasketøj") is on Friday. The local copy knows two of its moves: the planner moved it
 * from Monday 14 December to Wednesday (move 1) and the user moved it by hand to Friday (move 2); it also
 * holds a move of another task (move 3). The server knows a third laundry move the phone has not pulled yet
 * (move 4, from Wednesday to Thursday, before the move by hand).
 *
 * API (names chosen here), new package `app.stow.ui.task` (the task sheet of T-26 opens it):
 * - `data class HistoryState(taskId: String? = null, title: String = "", rows: List<HistoryRow> = emptyList())`:
 *   `taskId` is null while the history is closed; `title` the task's title from the plan; `rows` from
 *   `Moves.history`, newest first.
 * - T-26 (carried over from the review of PR #117): after `undo(row)` that move drops out of `rows`, and
 *   `undo` on a move that is no longer in `rows` sends nothing, so `UndoMoves` cannot be sent twice.
 * - `class HistoryFlow(plan: StateFlow<ShownPlan?>, loadMoves: suspend (taskId: String) ->
 *    ApiResult<MovesResponse>, enqueue: suspend (Action) -> Action)` with `val state: StateFlow<HistoryState>`,
 *   `suspend fun open(taskId: String)` (asks `loadMoves`; an `Ok` answer gives the server's moves, a
 *   `NetworkError` the local copy's), `suspend fun undo(row: HistoryRow)` (sends `row.undo`) and
 *   `fun close()`. The app passes `StowApi::taskMoves` as `loadMoves`.
 */
class HistoryFlowTest {
    private val now: Now = at(15, 0)
    private val monday: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)

    private val laundry = openTask("laundry", "Vasketøj")
    private val shop = openTask("shop", "Handle ind")

    @Suppress("LongParameterList") // one parameter per move field the tests vary
    private fun move(
        id: Long,
        task: TaskDto,
        from: LocalDate,
        to: LocalDate,
        reason: MoveReasonDto,
        actor: ActorDto,
    ): MoveDto =
        MoveDto(
            id = id,
            taskId = task.id,
            fromDate = from,
            fromTime = null,
            to = MoveTargetDto.Slot(to, null),
            reason = reason,
            actor = actor,
            madeAt = Instant.parse("2026-12-14T08:00:00Z") + (id * 10).toInt().minutes,
        )

    private val plannerMove = move(1, laundry, monday, WEDNESDAY, MoveReasonDto.Automatic, ActorDto.PLANNER)
    private val handMove = move(2, laundry, WEDNESDAY, FRIDAY, MoveReasonDto.ByHand, ActorDto.USER)
    private val shopMove = move(3, shop, TODAY, THURSDAY, MoveReasonDto.Push, ActorDto.USER)
    private val serverOnly =
        move(4, laundry, WEDNESDAY, THURSDAY, MoveReasonDto.Automatic, ActorDto.PLANNER)
            .copy(madeAt = Instant.parse("2026-12-14T08:15:00Z"))

    private fun copy(): ServerCopy =
        copyWith(
            tasks = listOf(laundry, shop),
            occurrences =
                listOf(
                    occurrenceOf(laundry).copy(repeatDate = monday, date = FRIDAY, moveCount = 2),
                    occurrenceOf(shop).copy(date = THURSDAY),
                ),
        ).copy(moves = listOf(plannerMove, handMove, shopMove))

    private lateinit var queue: FakeQueue
    private val asked = mutableListOf<String>()

    private fun flowWith(answer: ApiResult<MovesResponse>): HistoryFlow {
        queue = FakeQueue(copy()) { now }
        return HistoryFlow(
            queue.plan,
            { taskId ->
                asked += taskId
                answer
            },
            queue::enqueue,
        )
    }

    private val online = ApiResult.Ok(MovesResponse(listOf(plannerMove, serverOnly, handMove)))

    private fun HistoryFlow.moveIds(): List<Long> = state.value.rows.map { it.moveId }

    @Test
    fun `AC-38 the history is closed until a task's history is opened`() =
        runBlocking {
            val flow = flowWith(online)

            assertNull(flow.state.value.taskId)
            assertEquals(emptyList(), flow.state.value.rows)
        }

    @Test
    fun `AC-38 online it asks the server for the moves of that task`() =
        runBlocking {
            val flow = flowWith(online)

            flow.open(laundry.id)

            assertEquals(listOf(laundry.id), asked)
        }

    @Test
    fun `AC-38 online it lists every move the server knows newest first`() =
        runBlocking {
            val flow = flowWith(online)

            flow.open(laundry.id)

            assertEquals(listOf(2L, 4L, 1L), flow.moveIds())
        }

    @Test
    fun `AC-38 offline it lists the moves in the local copy newest first`() =
        runBlocking {
            val flow = flowWith(ApiResult.NetworkError)

            flow.open(laundry.id)

            assertEquals(listOf(2L, 1L), flow.moveIds())
        }

    @Test
    fun `AC-38 offline it lists only the moves of that task`() =
        runBlocking {
            val flow = flowWith(ApiResult.NetworkError)

            flow.open(shop.id)

            assertEquals(listOf(3L), flow.moveIds())
        }

    @Test
    fun `AC-38 each move has the old day the new day why and who made it`() =
        runBlocking {
            val flow = flowWith(ApiResult.NetworkError)

            flow.open(laundry.id)

            val newest =
                flow.state.value.rows
                    .first()
            assertEquals(WEDNESDAY, newest.fromDate)
            assertEquals(MoveTargetDto.Slot(FRIDAY, null), newest.to)
            assertEquals(ActorDto.USER, newest.actor)
            assertEquals(
                ActorDto.PLANNER,
                flow.state.value.rows
                    .last()
                    .actor,
            )
        }

    @Test
    fun `AC-38 the history names the task it belongs to`() =
        runBlocking {
            val flow = flowWith(online)

            flow.open(laundry.id)

            assertEquals(laundry.id, flow.state.value.taskId)
            assertEquals("Vasketøj", flow.state.value.title)
        }

    @Test
    fun `AC-38 Undo on a move sends UndoMoves for that move`() =
        runBlocking {
            val flow = flowWith(online)
            flow.open(laundry.id)

            flow.undo(
                flow.state.value.rows
                    .single { it.moveId == 4L },
            )

            assertEquals(listOf<Action>(Action.UndoMoves("action-1", listOf(4L))), queue.enqueued)
        }

    @Test
    fun `AC-38 every move offers its own Undo`() =
        runBlocking {
            val flow = flowWith(ApiResult.NetworkError)
            flow.open(laundry.id)

            flow.state.value.rows
                .forEach { flow.undo(it) }

            val expected =
                listOf<Action>(
                    Action.UndoMoves("action-1", listOf(2L)),
                    Action.UndoMoves("action-2", listOf(1L)),
                )
            assertEquals(expected, queue.enqueued)
        }

    @Test
    fun `AC-38 an undone move drops out of the history so its Undo cannot be tapped again`() =
        runBlocking<Unit> {
            val flow = flowWith(online)
            flow.open(laundry.id)

            flow.undo(
                flow.state.value.rows
                    .single { it.moveId == 4L },
            )

            assertEquals(listOf(2L, 1L), flow.moveIds())
        }

    @Test
    fun `AC-38 Undo on a move already undone sends UndoMoves only once`() =
        runBlocking<Unit> {
            val flow = flowWith(ApiResult.NetworkError)
            flow.open(laundry.id)
            val newest =
                flow.state.value.rows
                    .first()

            flow.undo(newest)
            flow.undo(newest)

            assertEquals(listOf<Action>(Action.UndoMoves("action-1", listOf(2L))), queue.enqueued)
        }

    @Test
    fun `AC-38 closing the history sends nothing`() =
        runBlocking {
            val flow = flowWith(online)
            flow.open(laundry.id)

            flow.close()

            assertNull(flow.state.value.taskId)
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-38 without a plan yet offline the history is empty`() =
        runBlocking {
            val noPlan = MutableStateFlow<ShownPlan?>(null)
            val flow = HistoryFlow(noPlan, { ApiResult.NetworkError }, { it })

            flow.open(laundry.id)

            assertEquals(emptyList(), flow.state.value.rows)
        }
}
