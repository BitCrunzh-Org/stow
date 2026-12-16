package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.MovesResponse
import app.stow.client.net.ApiResult
import app.stow.client.sync.ShownPlan
import app.stow.client.views.HistoryRow
import app.stow.client.views.Moves
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A task's move history (AC-38): [taskId] is null while it is closed; [title] the task's title from the plan;
 * [rows] its moves, newest first.
 */
data class HistoryState(
    val taskId: String? = null,
    val title: String = "",
    val rows: List<HistoryRow> = emptyList(),
)

/** What the move history reports (AC-38). */
interface HistoryActions {
    /** Undo on [row]'s move. */
    fun undo(row: HistoryRow)

    fun close()
}

/**
 * The move history's state holder (AC-38). Online the moves come from `GET /api/tasks/{id}/moves`
 * ([loadMoves], the app passes `StowApi::taskMoves`); without an answer they come from the local copy in
 * [plan]. Undo on a move goes to [enqueue] as `UndoMoves`.
 */
class HistoryFlow(
    private val plan: StateFlow<ShownPlan?>,
    private val loadMoves: suspend (String) -> ApiResult<MovesResponse>,
    private val enqueue: suspend (Action) -> Action,
) {
    private val shown = MutableStateFlow(HistoryState())

    val state: StateFlow<HistoryState> = shown.asStateFlow()

    /** Opens the history of task [taskId]: the server's moves when it answers, the local copy's otherwise. */
    suspend fun open(taskId: String) {
        val serverMoves = (loadMoves(taskId) as? ApiResult.Ok)?.value?.moves
        val current = plan.value ?: EMPTY_PLAN
        val title =
            current.tasks
                .firstOrNull { it.id == taskId }
                ?.title
                .orEmpty()
        shown.value = HistoryState(taskId, title, Moves.history(current, taskId, serverMoves))
    }

    /** Undoes the move of [row] (`UndoMoves`) and drops it from the history; a move no longer shown sends nothing. */
    suspend fun undo(row: HistoryRow) {
        if (row !in shown.value.rows) return
        shown.update { it.copy(rows = it.rows - row) }
        enqueue(row.undo)
    }

    /** Closes the history; nothing is sent. */
    fun close() {
        shown.value = HistoryState()
    }

    private companion object {
        /** Before the plan is loaded: no tasks and no local moves. */
        val EMPTY_PLAN = ShownPlan(emptyList(), emptyList(), emptyList(), null)
    }
}
